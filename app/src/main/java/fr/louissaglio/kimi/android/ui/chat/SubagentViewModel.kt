package fr.louissaglio.kimi.android.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.chat.AGENT_SWARM_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.AGENT_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.AgentRef
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.Conversation
import fr.louissaglio.kimi.android.data.chat.MAIN_AGENT_ID
import fr.louissaglio.kimi.android.data.chat.SessionState
import fr.louissaglio.kimi.android.data.chat.TaskControl
import fr.louissaglio.kimi.android.data.chat.TaskState
import fr.louissaglio.kimi.android.data.chat.Todo
import fr.louissaglio.kimi.android.data.chat.agentNextStepOf
import fr.louissaglio.kimi.android.data.chat.agentResumeCallOf
import fr.louissaglio.kimi.android.data.chat.agentResumeHintOf
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.di.DefaultDispatcher
import fr.louissaglio.kimi.android.navigation.Subagent
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Read-only page of one sub-agent: its conversation, todos and tasks are its own
 * agent's state, received while the page is started; its status, description and
 * background flag are the main agent's task for it, and its continuation hints the
 * result of the call that spawned it.
 */
@HiltViewModel
class SubagentViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
    @DefaultDispatcher
    private val rowsDispatcher: CoroutineDispatcher,
    private val imageBytesCache: ImageBytesCache,
) : ViewModel() {

    private val routeArgs: Subagent = savedStateHandle.toRoute()

    private val sessionId: String = routeArgs.sessionId
    private val subagentId: String = routeArgs.subagentId

    /** [items] is null until the conversation arrives; [error] is shown only when
     * there is nothing to display. [status] is null while nothing says it. */
    data class UiState(
        val subagentId: String,
        val sessionId: String,
        /** The sub-agent type, e.g. "coder". */
        val name: String? = null,
        val description: String? = null,
        val status: SubagentStatus? = null,
        val runInBackground: Boolean = false,
        val items: List<ChatItem>? = null,
        val error: String? = null,
        val isLoadingMoreHistory: Boolean = false,
        val todos: List<Todo>? = null,
        val jobs: List<Job> = emptyList(),
        /** The `task.background` target. */
        val taskId: String? = null,
        /** Set from the tap until the task reads detached. */
        val detaching: Boolean = false,
        /** The spawning call's `resume_hint:` and `next_step:` blocks, verbatim. */
        val resumeHint: String? = null,
        val nextStep: String? = null,
    ) {
        /** A running foreground sub-agent can be moved to the background. */
        val detachable: Boolean
            get() = status?.isRunning == true && taskId != null && !runInBackground

        /** The hint's `Agent(resume=…)` call, the composer prefill of Continue. */
        val resumePrefill: String?
            get() = resumeHint?.let(::agentResumeCallOf)

        val hasNextStep: Boolean
            get() = status != null && !status.isRunning && (resumeHint != null || nextStep != null)
    }

    sealed interface Effect {
        val message: String

        data class DetachedToBackground(override val message: String) : Effect

        /** The menu item is enabled again. */
        data class DetachFailed(override val message: String) : Effect
    }

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(UiState(subagentId = subagentId, sessionId = sessionId))

    private val conversationRows = ConversationRows()

    private class RowsOf(val conversation: Conversation, val tasks: Map<String, TaskState>, val rows: List<ChatItem>)

    /** Used on [rowsDispatcher] only, like [conversationRows] and [swarmRosters]. */
    private var rowsOf: RowsOf? = null

    private val swarmRosters = SwarmRosters()

    /** Observing the sub-agent subscribes it on the session's connection, which the
     * first observer opens: a page restored alone works too. */
    private var sessionJob: CoroutineJob? = null

    fun onScreenStarted() {
        if (sessionJob?.isActive == true) return
        sessionJob = viewModelScope.launch {
            chatRepository.observeSession(settingsRepository.current(), sessionId, subagentId)
                .throttleLatest(ROWS_INTERVAL_MILLIS)
                .map(::pageOf)
                .flowOn(rowsDispatcher)
                .collect { page -> uiState.update { page(it) } }
        }
    }

    fun onScreenStopped() {
        sessionJob?.cancel()
        sessionJob = null
    }

    /** The page's state from the session's, all but the local [UiState.detaching]. */
    private fun pageOf(state: SessionState): (UiState) -> UiState {
        val main = state.agent(MAIN_AGENT_ID)
        val child = state.agent(subagentId)
        val task = main.childTasks()[subagentId]
        val call = main.conversation?.spawnCallOf(subagentId, task)
        val ref = call?.agentRefs?.firstOrNull { it.agentId == subagentId }
        // An `AgentSwarm` call's description and task id are the swarm's, not a member's.
        val agentCall = call?.takeIf { it.name == AGENT_TOOL_NAME }
        // A swarm's result settles a member whose ended task this client did not see.
        val settled = call?.takeIf { it.name == AGENT_SWARM_TOOL_NAME }
            ?.let(swarmRosters::result)
            ?.members?.firstOrNull { it.agentId == subagentId }
        val fromResult = settled?.outcome?.toSubagentStatus()
        val fromTask = task?.subagentStatus()
        val status = when {
            fromTask != null && !fromTask.isRunning -> fromTask
            fromResult != null -> fromResult
            fromTask != null -> fromTask
            else -> child.conversation?.subagentStatus()
        }
        val conversation = child.conversation
        val items = conversation?.let { rowsFor(it, child.tasks) }
        val failure = state.failure ?: child.loadFailure
        val output = call?.output.orEmpty()
        val runInBackground = task?.detached ?: (call?.display?.background == true)
        return { current ->
            current.copy(
                name = agentCall?.display?.agentName,
                description = task?.description?.takeIf { it.isNotBlank() } ?: agentCall?.descriptionArgument() ?: settled?.item,
                status = status,
                runInBackground = runInBackground,
                items = items,
                error = failure?.toUserMessage(),
                isLoadingMoreHistory = child.loadingOlder,
                todos = child.todos,
                jobs = child.tasks.values.mapNotNull { it.toBackgroundJob() },
                taskId = task?.taskId ?: ref?.taskId ?: agentCall?.taskId ?: subagentId.takeIf { ref?.role == AgentRef.Role.Member },
                detaching = current.detaching && !runInBackground,
                resumeHint = call?.let { agentResumeHintOf(it.name, output) },
                nextStep = call?.let { agentNextStepOf(it.name, output) },
            )
        }
    }

    /** [tasks] link the child's own `Agent` calls that have no `agent_refs` yet. */
    private fun rowsFor(conversation: Conversation, tasks: Map<String, TaskState>): List<ChatItem> {
        rowsOf?.let { last -> if (last.conversation === conversation && last.tasks === tasks) return last.rows }
        return conversationRows.rows(conversation, tasks.values).also { rowsOf = RowsOf(conversation, tasks, it) }
    }

    /** A failure leaves the loaded turns as they are; reaching the top again retries. */
    fun onHistoryTopReached() {
        viewModelScope.launch { chatRepository.loadOlderTurns(settingsRepository.current(), sessionId, subagentId) }
    }

    suspend fun imageBytes(image: ChatMessage.Part.Image): ByteArray? =
        resolveImageBytes(chatRepository, settingsRepository, sessionId, image, rowsDispatcher, imageBytesCache)

    fun onRetry() {
        uiState.update { it.copy(error = null) }
        if (sessionJob?.isActive == true) chatRepository.reloadSession(sessionId, subagentId) else onScreenStarted()
    }

    /** No confirmation, as on the web client. A refusal (`40933`, e.g. a swarm member)
     * or a dropped connection enables the action again. */
    fun onDetachToBackground() {
        val state = uiState.value
        val taskId = state.taskId ?: return
        if (!state.detachable || state.detaching) return
        uiState.update { it.copy(detaching = true) }
        viewModelScope.launch {
            chatRepository.sendTaskControl(sessionId, TaskControl.Background, taskId)
                .onSuccess {
                    _effects.send(Effect.DetachedToBackground("Moved to background — it keeps running in Jobs"))
                }
                .onFailure { error ->
                    uiState.update { it.copy(detaching = false) }
                    _effects.send(Effect.DetachFailed(error.toUserMessage()))
                }
        }
    }
}
