package fr.louissaglio.kimi.android.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.MAIN_AGENT_ID
import fr.louissaglio.kimi.android.data.chat.TaskControl
import fr.louissaglio.kimi.android.data.chat.TaskOutcome
import fr.louissaglio.kimi.android.data.chat.TaskOutputTail
import fr.louissaglio.kimi.android.data.chat.TaskState
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.navigation.JobDetail
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The server has no REST read for a task: its state comes only from the socket's task
 * frames. The budget arrives as a route argument because no frame carries it.
 *
 * One `task.watch` per connection; a re-watch resumes at the held tail's byte end, so
 * a reconnect neither loses nor duplicates output. An ended task is never re-watched.
 */
@HiltViewModel
class JobDetailViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val routeArgs: JobDetail = savedStateHandle.toRoute()

    private val sessionId: String = routeArgs.sessionId
    private val taskId: String = routeArgs.taskId

    private val ownerAgentId: String? = routeArgs.ownerAgentId

    /** A sub-agent-owned task: its status comes from its agent's tasks, received while
     * the page is started, with no output and no Stop. */
    private val storeBacked = ownerAgentId != null && ownerAgentId != MAIN_AGENT_ID

    /** [status] is null until a task state is seen; [budgetSeconds] null means no
     * budget UI. */
    data class UiState(
        val taskId: String,
        val description: String? = null,
        val status: Job.Status? = null,
        val startedAt: Instant? = null,
        val completedAt: Instant? = null,
        val command: String? = null,
        val output: String? = null,
        val outputError: String? = null,
        val budgetSeconds: Int? = null,
        val budgetIsDefault: Boolean = false,
        val timedOut: Boolean = false,
        val storeBacked: Boolean = false,
        val isLoading: Boolean = false,
        /** The task ended unseen: its agent's tasks, received after the page opened,
         * no longer list it. */
        val outcomeUnknown: Boolean = false,
    )

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(
            UiState(
                taskId = taskId,
                budgetSeconds = routeArgs.budgetSeconds,
                budgetIsDefault = routeArgs.budgetIsDefault,
                timedOut = routeArgs.timedOut,
                description = routeArgs.description,
                command = routeArgs.command,
                storeBacked = storeBacked,
            ),
        )

    sealed interface Effect {
        val message: String

        data class StopFailed(override val message: String) : Effect
    }

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    // Main-thread state, mutated from viewModelScope.
    private var tail = TaskOutputTail()
    private var task: TaskState? = null
    private var started = false
    private var connectionId: Long? = null

    /** Null means no live watch. */
    private var watchedOn: Long? = null

    /** Bumped per watch so a stale reply is ignored. */
    private var watchGeneration = 0

    private var tailArrived = false

    /** The ended task's output is complete, or the server refused the watch. */
    private var watchDone = false

    private var watchRetries = 0

    init {
        if (!storeBacked) {
            collectTaskOutput()
            collectTaskFrames()
            collectConnection()
        }
    }

    /** Observing the owner subscribes it, so its tasks arrive. Its `task.list` lists
     * running tasks only and comes before its `turns` page: a task absent once the page
     * is in ended while nobody was subscribed. */
    private suspend fun observeOwnerTask(owner: String) {
        chatRepository.observeSession(settingsRepository.current(), sessionId, owner)
            .map { state -> state.agent(owner).let { it.tasks[taskId] to (it.conversation != null) } }
            .distinctUntilChanged()
            .collect { (task, loaded) ->
                when {
                    task != null -> uiState.update { it.withTask(task).copy(output = null, outcomeUnknown = false) }
                    loaded -> uiState.update { current ->
                        if (current.status == null || current.status == Job.Status.Running) {
                            current.copy(status = null, outcomeUnknown = true)
                        } else {
                            current
                        }
                    }
                }
            }
    }

    /** A task that ended before the subscription never gets a frame: the server does
     * not re-list ended tasks. */
    private fun collectTaskFrames() {
        viewModelScope.launch {
            chatRepository.observeTask(sessionId, MAIN_AGENT_ID, taskId).filterNotNull().collect { task ->
                this@JobDetailViewModel.task = task
                uiState.update { it.withTask(task) }
                finishEndedWatch()
            }
        }
    }

    /** Undispatched, so it subscribes before any watch is sent: the tail chunk that
     * follows the watch reply must find this collector. */
    private fun collectTaskOutput() {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            chatRepository.observeTaskOutput(sessionId, taskId).collect { chunk ->
                tail = tail.append(chunk)
                tailArrived = true
                uiState.update { it.copy(output = outputText(), isLoading = false) }
                finishEndedWatch()
            }
        }
    }

    /** A new connection has none of the previous one's watches: watch again. */
    private fun collectConnection() {
        viewModelScope.launch {
            chatRepository.observeSocketConnection(sessionId).collect { id ->
                connectionId = id
                watchRetries = 0
                if (id == null) {
                    watchedOn = null
                    uiState.update { it.copy(isLoading = false) }
                } else {
                    startWatch()
                }
            }
        }
    }

    private fun UiState.withTask(task: TaskState): UiState = copy(
        description = task.description.ifBlank { null } ?: description,
        status = if (task.isRunning) Job.Status.Running else task.outcome.toJobStatus(),
        startedAt = task.startedAt ?: startedAt,
        completedAt = task.endedAt,
        command = task.command ?: command,
        output = outputText(task),
        timedOut = timedOut || task.outcome == TaskOutcome.TimedOut,
    )

    private fun outputText(task: TaskState? = this.task): String? =
        tail.render().ifEmpty { null } ?: task?.resultSummary ?: task?.error

    private fun startWatch() {
        val connection = connectionId
        if (!started || watchDone || connection == null || watchedOn == connection) return
        watchedOn = connection
        tailArrived = false
        val generation = ++watchGeneration
        uiState.update { it.copy(isLoading = tail.isEmpty) }
        viewModelScope.launch {
            val result = chatRepository.watchTaskOutput(sessionId, taskId, sinceOffset = tail.endOffset, tailBytes = TAIL_BYTES)
            if (generation != watchGeneration) return@launch
            result.onSuccess { watchRetries = 0 }
            result.onFailure { error ->
                if (watchedOn == connection) watchedOn = null
                when {
                    error is DataError.Api -> {
                        // 40406 unknown task, 50003 output unreadable: retrying cannot help.
                        watchDone = true
                        uiState.update { it.copy(isLoading = false, outputError = error.toUserMessage()) }
                    }
                    // A control timeout on an open connection: no new connection will
                    // re-watch, so re-send here.
                    connectionId == connection && watchRetries < MAX_WATCH_RETRIES -> {
                        watchRetries++
                        startWatch()
                    }
                    else -> uiState.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    /** An ended task's first chunk is its final tail. */
    private fun finishEndedWatch() {
        if (task?.isRunning != false || watchedOn == null || !tailArrived) return
        stopWatch()
        watchDone = true
    }

    private fun stopWatch() {
        if (watchedOn == null) return
        watchedOn = null
        watchGeneration++
        chatRepository.unwatchTaskOutput(sessionId, taskId)
        uiState.update { it.copy(isLoading = false) }
    }

    /** The session's connection, held while started: the watch and Stop ride it. */
    private var holdJob: CoroutineJob? = null

    fun onScreenStarted() {
        if (holdJob?.isActive != true) {
            val owner = ownerAgentId?.takeIf { storeBacked }
            holdJob = viewModelScope.launch {
                if (owner != null) observeOwnerTask(owner) else chatRepository.holdSession(settingsRepository.current(), sessionId)
            }
        }
        if (storeBacked) return
        started = true
        startWatch()
    }

    /** Unwatches first, while the connection is still held. */
    fun onScreenStopped() {
        if (!storeBacked) {
            started = false
            stopWatch()
        }
        holdJob?.cancel()
        holdJob = null
    }

    override fun onCleared() {
        stopWatch()
    }

    /** No optimistic flip: the ended state arrives through the socket's task record. */
    fun onStop() {
        if (storeBacked || uiState.value.status != Job.Status.Running) return
        viewModelScope.launch {
            chatRepository.sendTaskControl(sessionId, TaskControl.Stop, taskId)
                .onFailure { error -> _effects.send(Effect.StopFailed(error.toUserMessage())) }
        }
    }

    internal companion object {
        const val TAIL_BYTES = 32 * 1024

        /** Per connection; each re-send follows a full control timeout. */
        const val MAX_WATCH_RETRIES = 3
    }
}
