package fr.louissaglio.kimi.android.ui.chat

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.attachments.AttachmentStore
import fr.louissaglio.kimi.android.data.chat.AgentState
import fr.louissaglio.kimi.android.data.chat.AgentStatus
import fr.louissaglio.kimi.android.data.chat.ApprovalDecision
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.ContextSummary
import fr.louissaglio.kimi.android.data.chat.ContextUsage
import fr.louissaglio.kimi.android.data.chat.Conversation
import fr.louissaglio.kimi.android.data.chat.Item
import fr.louissaglio.kimi.android.data.chat.MAIN_AGENT_ID
import fr.louissaglio.kimi.android.data.chat.MANAGED_KIMI_PROVIDER
import fr.louissaglio.kimi.android.data.chat.PendingQuestion
import fr.louissaglio.kimi.android.data.chat.PromptRequest
import fr.louissaglio.kimi.android.data.chat.QueuedPrompt
import fr.louissaglio.kimi.android.data.chat.ResolvedQuestion
import fr.louissaglio.kimi.android.data.chat.SentPrompt
import fr.louissaglio.kimi.android.data.chat.ServerModel
import fr.louissaglio.kimi.android.data.chat.SessionNotice
import fr.louissaglio.kimi.android.data.chat.SessionState
import fr.louissaglio.kimi.android.data.chat.TaskState
import fr.louissaglio.kimi.android.data.chat.Todo
import fr.louissaglio.kimi.android.data.sessions.Session
import fr.louissaglio.kimi.android.data.sessions.SessionWorktree
import fr.louissaglio.kimi.android.data.sessions.SessionsRepository
import fr.louissaglio.kimi.android.data.sessions.UnreadSessionsStore
import fr.louissaglio.kimi.android.data.sessions.displayName
import fr.louissaglio.kimi.android.data.sessions.displayNameFor
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.di.DefaultDispatcher
import fr.louissaglio.kimi.android.navigation.Chat
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val sessionsRepository: SessionsRepository,
    private val settingsRepository: SettingsRepository,
    private val attachmentStore: AttachmentStore,
    savedStateHandle: SavedStateHandle,
    private val unreadStore: UnreadSessionsStore,
    @DefaultDispatcher
    private val rowsDispatcher: CoroutineDispatcher,
    private val imageBytesCache: ImageBytesCache,
) : ViewModel() {

    private val routeArgs: Chat = savedStateHandle.toRoute()

    private val sessionId: String = routeArgs.sessionId

    // Optional navigation arguments from the session list: they let the top bar show
    // the right label immediately, before [refreshSessionInfo] confirms it.
    private val seedTitle: String? = routeArgs.title
    private val seedCwd: String? = routeArgs.cwd

    /** One pending permission request, surfaced as the approval card above the input
     * row. [agentId] is the asking agent, which the card names when it is a sub-agent.
     * [plan] is the Markdown of an `ExitPlanMode` review, which a plan review can lack. */
    data class PendingApproval(
        val approvalId: String,
        val toolName: String,
        val summary: String,
        val agentId: String = MAIN_AGENT_ID,
        val plan: String? = null,
        val isPlanReview: Boolean = false,
    )

    /** A failed model request waiting for attempt [nextAttempt] of [maxAttempts]. */
    data class StepRetry(
        val nextAttempt: Int,
        val maxAttempts: Int,
        val errorMessage: String,
    )

    /** The status line above the composer: [since] starts the elapsed readout, null
     * when the activity has no meaningful start (waiting on the user, a retry). */
    data class ActivityStatus(
        val text: String,
        val since: Instant? = null,
    )

    /** A model/effort switch held behind the cloud policy's confirmation dialog:
     * [target] is the picker value to commit on Continue. */
    data class PendingSwitch(
        val target: String,
        val fromLabel: String,
        val toLabel: String,
        val hint: String? = null,
        val warning: String? = null,
    )

    /** [items] is null until the conversation arrives; [error] is shown only when
     * there is nothing to display. */
    data class UiState(
        val sessionId: String,
        val items: List<ChatItem>? = null,
        val error: String? = null,
        /** The page before the first loaded turn is being read. */
        val isLoadingMoreHistory: Boolean = false,
        /** Top-bar label source (title → cwd basename); null until loaded. */
        val sessionTitle: String? = null,
        /** Null when the server sent no cwd. */
        val sessionCwd: String? = null,
        /** Null for a session working in the project directory. */
        val worktree: SessionWorktree? = null,
        /** The worktree action posted and not answered yet: the card's actions wait. */
        val worktreeAction: SessionWorktree.Action? = null,
        /** A turn runs, or a sent prompt or a continue waits for its turn to start. */
        val isWorking: Boolean = false,
        /** A continue was posted and its turn has not started yet: the footer's Continue
         * is disabled. */
        val isContinuing: Boolean = false,
        val isReconnecting: Boolean = false,
        val stepRetry: StepRetry? = null,
        /** When this screen saw the main agent become busy; null while idle. */
        val agentActiveSince: Instant? = null,
        /** The running turn's start. */
        val turnStartedAt: Instant? = null,
        /** The running turn's last running tool call. */
        val runningTool: RunningTool? = null,
        /** The latest server notice, shown as a banner until dismissed. */
        val notice: SessionNotice? = null,
        val inputText: String = "",
        val isSending: Boolean = false,
        /** In pick order. */
        val attachments: List<PendingAttachment> = emptyList(),
        /** In arrival order; the card shows the head and the size. */
        val pendingApprovals: List<PendingApproval> = emptyList(),
        /** In arrival order; the card shows the head and the size. */
        val pendingQuestions: List<PendingQuestion> = emptyList(),
        /** Head question's drafts: item id → ticked option ids. */
        val questionSelections: Map<String, Set<String>> = emptyMap(),
        /** Head question's drafts: item id → typed text. */
        val questionOtherTexts: Map<String, String> = emptyMap(),
        /** Index into the head question's items. */
        val questionStep: Int = 0,
        /** Local only: drafts are kept and the `AskUserQuestion` row reopens the card. */
        val questionCardMinimized: Boolean = false,
        /** An answered question viewed read-only; it takes the card slot while set. */
        val resolvedQuestionView: ResolvedQuestion? = null,
        val resolvedQuestionStep: Int = 0,
        /** Empty until the fetch lands, and after it failed. */
        val availableModels: List<ServerModel> = emptyList(),
        /** False while loading and after a failure, which hides the model chip. */
        val modelsAvailable: Boolean = false,
        val serverDefaultModel: String? = null,
        /** Null follows the server default. */
        val sessionModel: String? = null,
        /** Null follows the server default. */
        val sessionEffort: String? = null,
        /** Picker alias → upstream model id, for the client-config rules. */
        val modelAliases: Map<String, String> = emptyMap(),
        /** Thinking effort → its English description; empty when unknown. */
        val effortDescriptions: Map<String, String> = emptyMap(),
        /** Nothing is written until Continue. */
        val pendingModelSwitch: PendingSwitch? = null,
        val pendingEffortSwitch: PendingSwitch? = null,
        /** Null hides the permission chip. */
        val sessionPermission: String? = null,
        val swarmMode: Boolean = false,
        /** Null until the server reports a fill with a known limit. */
        val contextUsage: ContextUsage? = null,
        /** What fills the context, read when the ring's dialog opens; null until it arrives
         * and when it could not be read. */
        val contextSummary: ContextSummary? = null,
        /** Null or empty hides the todo widget. */
        val todos: List<Todo>? = null,
        /** Background tasks of the main agent; finished ones stay for the sheet. */
        val jobs: List<Job> = emptyList(),
        /** toolCallId → the members of that swarm call. */
        val swarmMembers: Map<String, List<SwarmMember>> = emptyMap(),
        /** Sub-agent id → its spawn description, which the cards' sub-agent badge shows. */
        val subagentNames: Map<String, String> = emptyMap(),
        /** The main agent's `compacting`: the server refuses Compact while it is true. */
        val isCompacting: Boolean = false,
    ) {
        val sessionLabel: String
            get() = sessionTitle ?: sessionId

        val isPreparingWorktree: Boolean
            get() = worktree?.setup == SessionWorktree.Setup.Running

        /** A steer skips the worktree's hold and would run in the project directory, so
         * a send while the worktree holds prompts goes to the prompt route. */
        val sendSteers: Boolean
            get() = isWorking && worktree?.holdsPrompts != true

        /** The worktree's state for a session that has one, else the project directory. */
        val topBarSubtitle: String?
            get() {
                val branch = worktree?.branch
                return when (worktree?.setup) {
                    SessionWorktree.Setup.Running -> "Preparing the worktree…"
                    SessionWorktree.Setup.Failed -> "The worktree could not be prepared"
                    SessionWorktree.Setup.Stopped -> "The worktree setup stopped"
                    SessionWorktree.Setup.Ready if branch != null -> "Worktree · $branch"
                    else -> sessionCwd
                }
            }

        /** Null hides the chip. */
        val currentModelLabel: String?
            get() {
                if (!modelsAvailable) return null
                val id = sessionModel ?: serverDefaultModel ?: return null
                return availableModels.firstOrNull { it.model == id }
                    ?.displayName?.takeIf { it.isNotBlank() } ?: id
            }

        val currentModel: ServerModel?
            get() = availableModels.firstOrNull { it.model == (sessionModel ?: serverDefaultModel) }

        /** Empty hides the effort section. */
        val supportedEfforts: List<String>
            get() = currentModel?.supportEfforts.orEmpty()

        /** Null when the session's effort is not one the current model lists (`off`, or no
         * effort reported): the chip then shows the model's default effort. */
        val selectedEffort: String?
            get() = sessionEffort?.takeIf { it in supportedEfforts }

        val defaultEffort: String?
            get() = currentModel?.defaultEffort

        /** Null on effort-less models: the chip shows the plain model name. */
        val effectiveEffort: String?
            get() = if (supportedEfforts.isEmpty()) null else selectedEffort ?: defaultEffort

        /** Managed Kimi models only, as on the web client. */
        val activeEffortDescription: String?
            get() = currentModel?.takeIf { it.provider == MANAGED_KIMI_PROVIDER }
                ?.let { effortDescriptions[effectiveEffort] }

        /** An unknown wire value, or none yet, hides the chip. */
        val currentPermissionMode: PermissionMode?
            get() = PermissionMode.fromWire(sessionPermission)

        /** Shown while the chat works or the agent is busy. The `agent` frame reads idle
         * between two chained turns; a busy agent while the chat does not work is
         * background work. */
        val activityStatus: ActivityStatus?
            get() {
                val since = agentActiveSince
                if (since == null && !isWorking) return null
                return when {
                    pendingApprovals.isNotEmpty() -> ActivityStatus("Waiting for approval")
                    pendingQuestions.isNotEmpty() -> ActivityStatus("Waiting for your answer")
                    stepRetry != null -> ActivityStatus("Retrying…")
                    isPreparingWorktree && turnStartedAt == null -> ActivityStatus("Waiting for the worktree…")
                    runningTool != null -> ActivityStatus("Running ${runningTool.name}…", runningTool.since)
                    isWorking -> ActivityStatus("Thinking…", turnStartedAt ?: since)
                    else -> ActivityStatus("Working in background…", since)
                }
            }
    }

    data class RunningTool(val name: String, val since: Instant)

    sealed interface Effect {
        /** Snackbar text, for every effect the screen does not handle itself. */
        val message: String

        data class RefreshFailed(override val message: String) : Effect

        /** The draft is in [UiState.inputText], a failed steer's put back there; the
         * snackbar's Retry re-calls [onSend]. */
        data class SendFailed(override val message: String) : Effect

        /** 40927: the server refused the prompt id; repeating the request cannot succeed,
         * so no Retry is offered. The draft stays. */
        data class SendRejected(override val message: String) : Effect

        /** The send was refused with 40931: another client holds the session's
         * occupancy lock. Only a second consecutive refusal offers the takeover. */
        data class SessionOccupied(
            override val message: String,
            val canTakeOver: Boolean,
        ) : Effect

        /** A 40932 send failure recovered by a reload; the draft is intact. */
        data class SessionReloaded(override val message: String) : Effect

        /** The prompt the worktree held could not start; its text is back in the composer
         * unless the user was typing another one. */
        data class HeldPromptFailed(override val message: String) : Effect

        /** The server's refusal (40943 when the setup moved on meanwhile); the card stays
         * as the session frames have it. */
        data class WorktreeActionFailed(override val message: String) : Effect

        /** A recovery step failed; the draft is intact and nothing was resubmitted. */
        data class SessionRecoveryFailed(override val message: String) : Effect

        data class TakeoverSucceeded(override val message: String) : Effect

        /** The turn is still running; the Stop action stays available. */
        data class StopFailed(override val message: String) : Effect

        /** The server's message (40940 nothing to continue, 40901 busy); the footer
         * still offers Continue. */
        data class ContinueFailed(override val message: String) : Effect

        /** A pick's write failed; the selector is back on the server's value. */
        data class PickFailed(override val message: String) : Effect

        /** The queued bubble stays. */
        data class CancelQueuedFailed(override val message: String) : Effect

        /** The card stays up: the request is still pending. */
        data class ApprovalFailed(override val message: String) : Effect

        data class QuestionFailed(override val message: String) : Effect

        /** Unreadable, or over [AttachmentStore.MAX_PICK_BYTES]. */
        data class AttachmentPickFailed(override val message: String) : Effect

        /** The screen hands [contentUri] to another app; [mimeType] is the download's
         * Content-Type. */
        data class OpenFile(val contentUri: Uri, val mimeType: String, val name: String) : Effect {
            // Never shown: the collector handles the effect itself.
            override val message: String get() = name
        }

        data class OpenAttachmentFailed(override val message: String) : Effect

        /** The server's own message: a 40910 refusal, or the title of the notice of a
         * compaction that did not finish. */
        data class CompactionFailed(override val message: String) : Effect

        /** A compaction completed while the chat was open. */
        data object ContextCompacted : Effect {
            override val message: String get() = "Context compacted"
        }

        /** Nothing changed: the job is still running. */
        data class JobCancelFailed(override val message: String) : Effect

        /** The jobs that did stop stay stopped. */
        data class JobsCancelFailed(val count: Int) : Effect {
            override val message: String get() = if (count == 1) "Could not stop 1 job" else "Could not stop $count jobs"
        }

        /** The user stays on the source session. */
        data class ForkFailed(override val message: String) : Effect

        data class SessionForked(val session: Session) : Effect {
            // Never shown: the collector navigates instead.
            override val message: String get() = session.displayName
        }

        data class OpenTurnChanges(val turnNumber: Int) : Effect {
            // Never shown: the collector navigates instead.
            override val message: String get() = "Turn $turnNumber"
        }

        data class TurnChangesFailed(override val message: String) : Effect
    }

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(
            UiState(
                sessionId = sessionId,
                sessionTitle = if (seedTitle != null || seedCwd != null) {
                    displayNameFor(sessionId, seedTitle, seedCwd)
                } else {
                    null
                },
                sessionCwd = seedCwd,
                worktree = SessionWorktree(branch = null, setup = SessionWorktree.Setup.Running, heldPrompt = null)
                    .takeIf { routeArgs.preparingWorktree },
            ),
        )

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private val attachments = ChatAttachments(
        scope = { viewModelScope },
        attachmentStore = attachmentStore,
        chatRepository = chatRepository,
        settingsRepository = settingsRepository,
        sessionId = sessionId,
        updateState = { transform -> uiState.update(transform) },
        sendEffect = { effect -> _effects.send(effect) },
        decodeDispatcher = rowsDispatcher,
        imageBytesCache = imageBytesCache,
    )

    private val questions = QuestionWizard(
        scope = { viewModelScope },
        chatRepository = chatRepository,
        settingsRepository = settingsRepository,
        sessionId = sessionId,
        state = { uiState.value },
        updateState = { transform -> uiState.update(transform) },
        sendEffect = { effect -> _effects.send(effect) },
    )

    private val jobsStore = JobsStore(
        scope = { viewModelScope },
        chatRepository = chatRepository,
        sessionId = sessionId,
        state = { uiState.value },
        updateState = { transform -> uiState.update(transform) },
        sendEffect = { effect -> _effects.send(effect) },
    )

    private val approvals = ApprovalQueue(
        scope = { viewModelScope },
        chatRepository = chatRepository,
        settingsRepository = settingsRepository,
        sessionId = sessionId,
        state = { uiState.value },
        updateState = { transform -> uiState.update(transform) },
        sendEffect = { effect -> _effects.send(effect) },
    )

    private val picks = SessionPicks(
        scope = { viewModelScope },
        chatRepository = chatRepository,
        settingsRepository = settingsRepository,
        sessionId = sessionId,
        state = { uiState.value },
        updateState = { transform -> uiState.update(transform) },
        sendEffect = { effect -> _effects.send(effect) },
    )

    private val sendRecovery = SendFailureRecovery(
        scope = { viewModelScope },
        sessionsRepository = sessionsRepository,
        settingsRepository = settingsRepository,
        sessionId = sessionId,
        sendEffect = { effect -> _effects.send(effect) },
    )

    /** A prompt shown before the conversation carries it: one this client sent, or one
     * the queue lists. */
    private data class PromptEcho(val promptId: String, val row: ChatItem.UserMessage)

    /** The main agent's conversation, as last received. */
    private val conversation = MutableStateFlow<Conversation?>(null)

    /** The main agent's tasks, as last received. */
    private val tasks = MutableStateFlow<Collection<TaskState>>(emptyList())

    /** Dropped once an item of [conversation] carries their prompt id. */
    private val echoes = MutableStateFlow<List<PromptEcho>>(emptyList())

    /** The queued prompts in queue order, as `GET .../prompts` last listed them. */
    private val queuedPromptIds = MutableStateFlow<List<String>>(emptyList())

    /** The main agent's `compacting`, as last received. */
    private val compacting = MutableStateFlow(false)

    private val conversationRows = ConversationRows(offersContinue = true)

    private val swarmRosters = SwarmRosters()

    init {
        viewModelScope.launch {
            combine(conversation.filterNotNull(), tasks, echoes, queuedPromptIds, compacting, ::RowsInput)
                .throttleLatest(ROWS_INTERVAL_MILLIS)
                .map(::rowsOf)
                .flowOn(rowsDispatcher)
                .collect { (rows, swarms) -> uiState.update { it.copy(items = rows, swarmMembers = swarms, error = null) } }
        }
    }

    private data class RowsInput(
        val conversation: Conversation,
        val tasks: Collection<TaskState>,
        val echoes: List<PromptEcho>,
        val queue: List<String>,
        val compacting: Boolean,
    )

    /** Runs on [rowsDispatcher], one input at a time. Returns the rows and the members
     * of each swarm call. The conversation holds no running compaction: its pending
     * divider follows the agent's status. */
    private fun rowsOf(input: RowsInput): Pair<List<ChatItem>, Map<String, List<SwarmMember>>> {
        val swarms = swarmRosters.byCall(AgentState(conversation = input.conversation, tasks = input.tasks.associateBy { it.taskId }))
        val rows = conversationRows.rows(input.conversation, input.tasks)
        val carried = if (input.echoes.isEmpty()) emptySet() else input.conversation.promptIds()
        val echoRows = input.echoes.filter { it.promptId !in carried }.map { echo ->
            if (echo.row.steerWaiting) return@map echo.row
            echo.row.copy(queued = input.queue.indexOf(echo.promptId).takeIf { it >= 0 }?.plus(1))
        }
        val pendingDivider = listOfNotNull(ChatItem.CompactionDivider(LIVE_COMPACTION_DIVIDER_ID, pending = true).takeIf { input.compacting })
        return rows + echoRows + pendingDivider to swarms
    }

    /** The session's connection is held while the screen is started. */
    private var sessionJob: CoroutineJob? = null

    /** The session state last applied, to apply only what changed. */
    private var applied: SessionState? = null

    /** The load failure last reported: the state keeps it, and it is reported once. */
    private var reportedFailure: Throwable? = null

    fun onScreenStarted() {
        if (sessionJob?.isActive != true) {
            applied = null
            // The retained status says nothing about when the agent became busy again.
            uiState.update { it.copy(agentActiveSince = null) }
            sessionJob = viewModelScope.launch { observeSession() }
        }
        // Also covers a process-death restore, which lands here without a list tap.
        viewModelScope.launch { unreadStore.clear(settingsRepository.current().serverUrl, sessionId) }
        refreshSessionInfo()
        picks.loadModels()
    }

    fun onScreenStopped() {
        sessionJob?.cancel()
        sessionJob = null
    }

    /** The session is being left for good. */
    override fun onCleared() {
        chatRepository.releaseSession(sessionId)
    }

    fun onRetry() {
        uiState.update { it.copy(error = null) }
        if (sessionJob?.isActive == true) chatRepository.reloadSession(sessionId) else onScreenStarted()
    }

    private suspend fun observeSession() = coroutineScope {
        // Subscribed before the connection opens: a notice is not sent again.
        launch(start = CoroutineStart.UNDISPATCHED) {
            chatRepository.observeNotices(sessionId).collect { notice ->
                when {
                    notice.agentId != MAIN_AGENT_ID -> Unit
                    notice.code == COMPACTION_CANCELLED_NOTICE -> _effects.send(Effect.CompactionFailed(notice.title))
                    else -> uiState.update { it.copy(notice = notice) }
                }
            }
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            chatRepository.observeCompactions(sessionId).collect { live ->
                if (live.agentId == MAIN_AGENT_ID) _effects.send(Effect.ContextCompacted)
            }
        }
        // Queue changes are not pushed: what was queued while away is read again.
        loadPromptQueue()
        chatRepository.observeSession(settingsRepository.current(), sessionId).collect(::apply)
    }

    private suspend fun apply(state: SessionState) {
        val previous = applied
        applied = state
        val main = state.agent(MAIN_AGENT_ID)
        val previousMain = previous?.agent(MAIN_AGENT_ID)
        val failure = state.failure ?: main.loadFailure
        if (failure != reportedFailure) {
            reportedFailure = failure
            if (failure != null) reportLoadFailure(failure)
        }
        if (main.conversation !== previousMain?.conversation) onConversation(main.conversation)
        if (main.loadingOlder != uiState.value.isLoadingMoreHistory) uiState.update { it.copy(isLoadingMoreHistory = main.loadingOlder) }
        if (main.status != previousMain?.status) onAgentStatus(main.status)
        if (main.contextUsage != previousMain?.contextUsage) uiState.update { it.copy(contextUsage = main.contextUsage) }
        if (main.todos != previousMain?.todos) uiState.update { it.copy(todos = main.todos) }
        if (main.tasks != previousMain?.tasks) onTasks(main)
        if (state.approvals != previous?.approvals) approvals.onPending(state.approvals)
        if (state.questions != previous?.questions) questions.onPending(state.questions)
        // After a restart the retained frame can be stale: the read at start replaces it.
        if (previous != null && state.session != null && state.session !== previous.session) {
            sessionUpdates++
            showWorktree(state.session.worktree)
        }
        val reconnecting = state.connection == SessionState.Connection.Reconnecting
        if (reconnecting != uiState.value.isReconnecting) {
            uiState.update { it.copy(isReconnecting = reconnecting) }
            // The frames sent during the gap are lost.
            if (!reconnecting && state.connection == SessionState.Connection.Open) refreshSessionInfo()
        }
    }

    private fun onTasks(main: AgentState) {
        tasks.value = main.tasks.values
        jobsStore.onTasks(main.tasks.values)
        val names = main.childTasks().mapValues { it.value.description }.filterValues { it.isNotBlank() }
        if (names != uiState.value.subagentNames) uiState.update { it.copy(subagentNames = names) }
    }

    private fun onConversation(update: Conversation?) {
        val wasRunning = conversation.value?.turns?.lastOrNull()?.running == true
        conversation.value = update
        val last = update?.turns?.lastOrNull()
        // A prompt withdrawn elsewhere sends no frame: the queue says it is gone.
        if (wasRunning && last != null && !last.running && !last.continuesWithNextTurn && echoes.value.isNotEmpty()) {
            loadPromptQueue()
        }
        if (update != null && echoes.value.isNotEmpty()) {
            val carried = update.promptIds()
            val started = echoes.value.filter { it.promptId in carried }
            if (started.isNotEmpty()) {
                echoes.update { current -> current.filterNot { it.promptId in carried } }
                // The positions of the prompts still queued moved up.
                if (started.any { it.promptId in queuedPromptIds.value }) loadPromptQueue()
            }
        }
        if (update != null) settleLandedSteer(update.promptIds())
        refreshTurnState()
    }

    /** A steer the conversation carries has landed, whatever its request answers. While
     * the request is still out, this ends the send. After the request failed, the draft
     * put back for Retry goes, unless the user changed it. */
    private fun settleLandedSteer(carried: Set<String>) {
        val waiting = pendingSteer
        if (waiting != null && waiting.prompt.request.promptId in carried) {
            pendingSteer = null
            unsent = null
            sendRecovery.onSendSucceeded()
            uiState.update { it.copy(isSending = false) }
            return
        }
        val failed = unsent?.takeIf { it.steer && it.request.promptId in carried } ?: return
        unsent = null
        uiState.update {
            if (it.inputText.trim() == failed.text && it.attachments.map(PendingAttachment::localId) == failed.attachmentIds) {
                it.copy(inputText = "", attachments = emptyList())
            } else {
                it
            }
        }
    }

    private fun onAgentStatus(status: AgentStatus?) {
        if (status == null) return
        compacting.value = status.compacting
        uiState.update {
            it.copy(
                agentActiveSince = if (status.running) it.agentActiveSince ?: Instant.now() else null,
                isCompacting = status.compacting,
            )
        }
        picks.onServerStatus(status)
    }

    /** The working state, the retry line and the running tool, from the running turn
     * and the prompts sent but not started yet. A turn that ended into the next one
     * keeps the chat working until that one starts, and so does a continued turn: the
     * continue is over once another turn is the last one. */
    private fun refreshTurnState() {
        val last = conversation.value?.turns?.lastOrNull()
        if (last?.turnId != continuedTurnId) continuedTurnId = null
        val continuing = continuedTurnId != null
        val turn = last?.takeIf { it.running }
        val chained = last?.takeIf { it.continuesWithNextTurn }
        val queued = queuedPromptIds.value
        // A failed or stopped setup keeps its prompt until the user acts on the worktree.
        val stalled = uiState.value.worktree?.setup.let { it == SessionWorktree.Setup.Failed || it == SessionWorktree.Setup.Stopped }
        val waiting = !stalled && echoes.value.any { it.promptId !in queued }
        val tool = turn?.items?.lastOrNull { it is Item.ToolCall && it.running } as? Item.ToolCall
        uiState.update {
            it.copy(
                isWorking = turn != null || chained != null || waiting || continuing,
                isContinuing = continuing,
                stepRetry = turn?.retry?.let { retry -> StepRetry(retry.nextAttempt, retry.maxAttempts, retry.errorMessage) },
                runningTool = tool?.let { running ->
                    RunningTool(running.name, running.startedAt ?: turn.startedAt ?: Instant.now())
                },
                turnStartedAt = (turn ?: chained)?.startedAt,
            )
        }
    }

    private var queueJob: CoroutineJob? = null

    /** Prompts another client queued show as queued echoes too, and an echo the
     * queue no longer holds, active or queued, and the conversation does not carry
     * was withdrawn: it goes. Only the echoes that predate the read can go, so a
     * prompt sent meanwhile stays, and so does a waiting steer: its request or the
     * conversation settles it. A failed read leaves the echoes as they are. */
    private fun loadPromptQueue() {
        queueJob?.cancel()
        val known = echoes.value.filterNot { it.row.steerWaiting }.mapTo(HashSet()) { it.promptId }
        queueJob = viewModelScope.launch {
            chatRepository.getPromptQueue(settingsRepository.current(), sessionId).onSuccess { queue ->
                val carried = conversation.value?.promptIds().orEmpty()
                val held = queue.queued.mapTo(HashSet()) { it.promptId } + listOfNotNull(queue.active?.promptId)
                // The queue never lists the prompt the server holds for the worktree, and the
                // session object that names it can come after this read.
                val worktree = uiState.value.worktree
                val holding = worktree?.setupHolds == true
                val heldForWorktree = worktree?.waitingPrompt?.promptId
                echoes.update { current ->
                    val shown = current.mapTo(HashSet()) { it.promptId }
                    current.filterNot {
                        it.promptId in known && it.promptId !in held && it.promptId !in carried &&
                            !holding && it.promptId != heldForWorktree
                    } +
                        queue.queued
                            .filter { it.promptId !in shown && it.promptId !in carried }
                            .map { it.toEcho() }
                }
                queuedPromptIds.value = queue.queued.map { it.promptId }
                refreshTurnState()
            }
        }
    }

    /** No frame follows a withdrawal: the bubble goes here, and the prompts behind it
     * move up. A queue read in flight may predate the withdrawal, so it is read again.
     * The route stops the turn of a prompt that started, so one the conversation
     * already carries is left alone. */
    fun onCancelQueuedPrompt(promptId: String) {
        if (conversation.value?.promptIds()?.contains(promptId) == true) return
        viewModelScope.launch {
            chatRepository.withdrawQueuedPrompt(settingsRepository.current(), sessionId, promptId)
                .onSuccess {
                    echoes.update { current -> current.filterNot { it.promptId == promptId } }
                    queuedPromptIds.update { it - promptId }
                    refreshTurnState()
                    if (queueJob?.isActive == true) loadPromptQueue()
                }
                .onFailure { error -> _effects.send(Effect.CancelQueuedFailed(error.toUserMessage())) }
        }
    }

    private fun QueuedPrompt.toEcho(): PromptEcho = PromptEcho(
        promptId,
        ChatItem.UserMessage(
            id = promptId,
            text = message.parts.filterIsInstance<ChatMessage.Part.Text>().joinToString("\n") { it.text },
            attachments = message.parts.filterIsInstance<ChatMessage.Part.Attachment>(),
            images = message.parts.filterIsInstance<ChatMessage.Part.Image>(),
            createdAt = message.createdAt,
        ),
    )

    /** Full-screen while nothing renders, a snackbar otherwise. */
    private suspend fun reportLoadFailure(error: Throwable) {
        if (uiState.value.items.isNullOrEmpty()) {
            uiState.update { it.copy(error = error.toUserMessage()) }
        } else {
            _effects.send(Effect.RefreshFailed(error.toUserMessage()))
        }
    }

    /** A failure leaves the loaded turns as they are; reaching the top again retries.
     * An unknown session or agent shows as the load failure. */
    fun onHistoryTopReached() {
        viewModelScope.launch { chatRepository.loadOlderTurns(settingsRepository.current(), sessionId) }
    }

    fun onDismissNotice() {
        uiState.update { it.copy(notice = null) }
    }

    fun onInputChange(value: String) {
        uiState.update { it.copy(inputText = value) }
    }

    fun onAttachmentsPicked(uris: List<Uri>) = attachments.onPicked(uris)

    fun onAttachmentRemoved(localId: String) = attachments.onRemoved(localId)

    suspend fun imageBytes(image: ChatMessage.Part.Image): ByteArray? = attachments.imageBytes(image)

    fun onOpenAttachment(attachment: ChatMessage.Part.Attachment) = attachments.onOpen(attachment)

    fun onOpenAttachmentFailed(name: String) = attachments.onOpenFailed(name)

    /** A send whose answer did not arrive: the server may have accepted it. [steer] is
     * the route it took; the server tells a repeat from a new prompt by route and body. */
    private data class UnsentPrompt(
        val text: String,
        val attachmentIds: List<String>,
        val steer: Boolean,
        val request: PromptRequest,
    )

    /** Sending the draft it was built from repeats its request; an edit makes a new one. */
    private var unsent: UnsentPrompt? = null

    /** A steer whose request is out. [attachments] are the chips it took from the
     * composer, put back if it fails. */
    private class PendingSteer(val prompt: UnsentPrompt, val attachments: List<PendingAttachment>)

    /** The server answers a steer only once it lands, which waits for a running tool
     * call to end: meanwhile its echo shows as waiting and the composer is free, but
     * Steer stays disabled, one steer at a time. */
    private var pendingSteer: PendingSteer? = null

    /**
     * POSTs the current input: a new prompt while the session is idle, a steer into the
     * running turn while it is busy (docs/server-api.md, Steer). No-ops when text and
     * attachments are both empty, or while a send is in flight, which covers the whole
     * upload phase. A failed upload marks its chip and posts no prompt. A send keeps its
     * text in the field until its answer; a steer leaves it at once for its waiting
     * echo and puts it back if it fails. On failure [SendFailureRecovery] decides what
     * the user is offered.
     */
    fun onSend() {
        val state = uiState.value
        val text = state.inputText.trim()
        if ((text.isEmpty() && state.attachments.isEmpty()) || state.isSending) return
        uiState.update { it.copy(isSending = true) }
        picks.bindDefaultIfModelMissing()
        viewModelScope.launch {
            val settings = settingsRepository.current()
            val attachmentIds = state.attachments.map { it.localId }
            val prompt = unsent?.takeIf { it.text == text && it.attachmentIds == attachmentIds } ?: run {
                val uploaded = attachments.uploadAll(settings, state.attachments) ?: return@launch
                val request = chatRepository.newPrompt(text, uploaded)
                UnsentPrompt(text, attachmentIds, steer = state.sendSteers, request)
            }
            unsent = prompt
            if (prompt.steer) steer(settings, prompt) else send(settings, prompt)
        }
    }

    private suspend fun send(settings: ServerSettings, prompt: UnsentPrompt) {
        val request = prompt.request
        chatRepository.sendPrompt(settings, sessionId, request)
            .onSuccess { sent ->
                unsent = null
                if (sent.status == SentPrompt.Status.Refused) {
                    uiState.update { it.copy(isSending = false) }
                    _effects.send(Effect.SendFailed(PROMPT_REFUSED_MESSAGE))
                    return@onSuccess
                }
                sendRecovery.onSendSucceeded()
                // The turn and its user message can arrive before this answer, and a
                // queue read can have listed the prompt before a repeat's answer.
                if (conversation.value?.promptIds()?.contains(sent.promptId) != true) {
                    val echo = request.toEcho(steerWaiting = false)
                    echoes.update { current -> if (current.any { it.promptId == sent.promptId }) current else current + echo }
                }
                if (sent.status == SentPrompt.Status.Queued) loadPromptQueue()
                uiState.update { it.copy(inputText = "", attachments = emptyList(), isSending = false) }
                refreshTurnState()
            }
            .onFailure { error ->
                uiState.update { it.copy(isSending = false) }
                if (!sendRecovery.onSendFailed(error)) unsent = null
            }
    }

    /** The conversation can settle the steer before its answer arrives
     * ([settleLandedSteer]); the answer is then ignored. */
    private suspend fun steer(settings: ServerSettings, prompt: UnsentPrompt) {
        val request = prompt.request
        val pending = PendingSteer(prompt, uiState.value.attachments)
        pendingSteer = pending
        if (conversation.value?.promptIds()?.contains(request.promptId) != true) {
            echoes.update { current -> current.filterNot { it.promptId == request.promptId } + request.toEcho(steerWaiting = true) }
        }
        uiState.update {
            it.copy(inputText = if (it.inputText.trim() == prompt.text) "" else it.inputText, attachments = emptyList())
        }
        refreshTurnState()
        val result = chatRepository.steer(settings, sessionId, request)
        if (pendingSteer !== pending) return
        pendingSteer = null
        result
            .onSuccess { sent ->
                if (sent.status == SentPrompt.Status.Refused) {
                    unsent = null
                    putBackFailedSteer(pending)
                    _effects.send(Effect.SendFailed(PROMPT_REFUSED_MESSAGE))
                    return@onSuccess
                }
                unsent = null
                sendRecovery.onSendSucceeded()
                echoes.update { current ->
                    current.map { if (it.promptId == request.promptId) it.copy(row = it.row.copy(steerWaiting = false)) else it }
                }
                uiState.update { it.copy(isSending = false) }
                refreshTurnState()
            }
            .onFailure { error ->
                putBackFailedSteer(pending)
                if (!sendRecovery.onSendFailed(error)) unsent = null
            }
    }

    /** The echo goes and the draft comes back, unless the user typed another one. */
    private fun putBackFailedSteer(steer: PendingSteer) {
        val promptId = steer.prompt.request.promptId
        echoes.update { current -> current.filterNot { it.promptId == promptId } }
        uiState.update {
            if (it.inputText.isBlank() && it.attachments.isEmpty()) {
                it.copy(inputText = steer.prompt.text, attachments = steer.attachments, isSending = false)
            } else {
                it.copy(isSending = false)
            }
        }
        refreshTurnState()
    }

    private fun PromptRequest.toEcho(steerWaiting: Boolean): PromptEcho = PromptEcho(
        promptId,
        ChatItem.UserMessage(
            id = promptId,
            text = text,
            attachments = attachments.filterNot { it.isImage }
                .map { ChatMessage.Part.Attachment(it.name, it.mediaType, it.sizeBytes, it.id) },
            images = attachments.filter { it.isImage }
                .map { ChatMessage.Part.Image(base64Data = null, fileId = it.id, name = it.name) },
            steerWaiting = steerWaiting,
        ),
    )

    fun onTakeOverSession() = sendRecovery.onTakeOver()

    /** Nothing is cleared locally: the turn's end arrives with the conversation. */
    fun onStop() {
        if (!uiState.value.isWorking) return
        viewModelScope.launch {
            chatRepository.cancelTurn(settingsRepository.current(), sessionId)
                .onFailure { error -> _effects.send(Effect.StopFailed(error.toUserMessage())) }
        }
    }

    /** The stopped turn a continue was posted for, while it is still the last turn. */
    private var continuedTurnId: String? = null

    /** The resumed turn arrives with the conversation; no prompt echo is added, since
     * the server opens it without a `user_message`. */
    fun onContinueTurn() {
        val last = conversation.value?.turns?.lastOrNull() ?: return
        if (continuedTurnId != null || !last.continuable) return
        continuedTurnId = last.turnId
        refreshTurnState()
        viewModelScope.launch {
            chatRepository.continueSession(settingsRepository.current(), sessionId)
                .onFailure { error ->
                    if (continuedTurnId == last.turnId) continuedTurnId = null
                    refreshTurnState()
                    _effects.send(Effect.ContinueFailed(error.toUserMessage()))
                }
        }
    }

    /**
     * POSTs `:compact`; the server refuses it (40910) while a turn runs or a compaction
     * is in progress. Nothing is set on the ACK: the compacting state follows the
     * `agent` frame, which can already have said the compaction ended.
     */
    fun onCompact() {
        val state = uiState.value
        if (state.isWorking || state.isCompacting) return
        viewModelScope.launch {
            chatRepository.compact(settingsRepository.current(), sessionId)
                .onFailure { error -> _effects.send(Effect.CompactionFailed(error.toUserMessage())) }
        }
    }

    private var contextSummaryJob: CoroutineJob? = null

    /** Reads the breakdown afresh on every opening: the previous one is dropped first, and
     * a failure leaves the dialog with the ring's numbers only. */
    fun onContextDetailsOpened() {
        contextSummaryJob?.cancel()
        uiState.update { it.copy(contextSummary = null) }
        contextSummaryJob = viewModelScope.launch {
            chatRepository.getContextSummary(settingsRepository.current(), sessionId)
                .onSuccess { summary -> uiState.update { it.copy(contextSummary = summary) } }
        }
    }

    /**
     * Opens the file-changes screen for the newest main turn that has a turn number:
     * a system turn (a compaction) has none and changes no file.
     */
    fun onFilesChanged() {
        val turnNumber = conversation.value?.turns?.lastOrNull { it.turnNumber != null }?.turnNumber
        viewModelScope.launch {
            _effects.send(
                if (turnNumber == null) Effect.TurnChangesFailed("No turns yet") else Effect.OpenTurnChanges(turnNumber),
            )
        }
    }

    /** No-ops while a turn runs: the server rejects a busy fork with 40901. */
    fun onFork() {
        if (uiState.value.isWorking) return
        viewModelScope.launch {
            sessionsRepository.forkSession(settingsRepository.current(), sessionId)
                .onSuccess { fork -> _effects.send(Effect.SessionForked(fork)) }
                .onFailure { error -> _effects.send(Effect.ForkFailed(error.toUserMessage())) }
        }
    }

    fun onAllow() = approvals.decide(ApprovalDecision.Approve)

    fun onAllowForSession() = approvals.decide(ApprovalDecision.ApproveForSession)

    /** A blank [feedback] denies without one. */
    fun onDeny(feedback: String) = approvals.decide(ApprovalDecision.Reject(feedback.trim().ifEmpty { null }))

    fun onQuestionOptionPicked(itemId: String, optionId: String) = questions.onOptionPicked(itemId, optionId)

    fun onQuestionOptionToggled(itemId: String, optionId: String) = questions.onOptionToggled(itemId, optionId)

    fun onQuestionOtherTextChange(itemId: String, text: String) = questions.onOtherTextChange(itemId, text)

    fun onQuestionNext() = questions.onNext()

    fun onQuestionBack() = questions.onBack()

    fun onSubmitQuestion() = questions.onSubmit()

    fun onDismissQuestion() = questions.onDismiss()

    fun onMinimizeQuestion() = questions.onMinimize()

    fun onReopenQuestion() = questions.onReopen()

    fun onToggleQuestionCard() = questions.onToggle()

    fun onQuestionRowTapped(toolCallId: String, input: String, output: String) =
        questions.onRowTapped(toolCallId, input, output)

    fun onCloseResolvedQuestion() = questions.onCloseResolvedQuestion()

    fun onResolvedQuestionNext() = questions.onResolvedNext()

    fun onResolvedQuestionBack() = questions.onResolvedBack()

    /** Its ended state flips the row. */
    fun onCancelJob(taskId: String) = jobsStore.cancel(taskId)

    fun onCancelJobs(taskIds: List<String>) = jobsStore.cancelAll(taskIds)

    fun onModelPicked(model: String) = picks.onModelPicked(model)

    fun onModelSwitchConfirmed() = picks.onModelSwitchConfirmed()

    fun onModelSwitchDismissed() = picks.onModelSwitchDismissed()

    fun onEffortPicked(effort: String) = picks.onEffortPicked(effort)

    fun onEffortSwitchConfirmed() = picks.onEffortSwitchConfirmed()

    fun onEffortSwitchDismissed() = picks.onEffortSwitchDismissed()

    fun onPermissionModeSelected(mode: PermissionMode) = picks.onPermissionModeSelected(mode)

    fun onSwarmModeToggled() = picks.onSwarmModeToggled()

    /** The session objects of frames and of worktree action answers applied since the
     * screen was created. */
    private var sessionUpdates = 0

    private var sessionInfoJob: CoroutineJob? = null

    /** A failure leaves the fields as they are: the top bar falls back to the id. A newer
     * read replaces an older one, and the worktree of a frame or an action answer that
     * arrives while the read is out wins over its answer's. */
    private fun refreshSessionInfo() {
        sessionInfoJob?.cancel()
        val updatesBefore = sessionUpdates
        sessionInfoJob = viewModelScope.launch {
            sessionsRepository.getSession(settingsRepository.current(), sessionId)
                .onSuccess { session ->
                    uiState.update { it.copy(sessionTitle = session.displayName, sessionCwd = session.cwd) }
                    if (sessionUpdates == updatesBefore) showWorktree(session.worktree)
                }
        }
    }

    /** One action at a time. Its answer shows unless a frame came meanwhile: the frames
     * carry the setup's later steps, which the answer can predate. */
    fun onWorktreeAction(action: SessionWorktree.Action) {
        if (uiState.value.worktreeAction != null) return
        uiState.update { it.copy(worktreeAction = action) }
        val updatesBefore = sessionUpdates
        viewModelScope.launch {
            sessionsRepository.actOnWorktree(settingsRepository.current(), sessionId, action)
                .onSuccess { session ->
                    uiState.update { it.copy(worktreeAction = null) }
                    if (sessionUpdates == updatesBefore) {
                        sessionUpdates++
                        showWorktree(session.worktree)
                    }
                }
                .onFailure { error ->
                    uiState.update { it.copy(worktreeAction = null) }
                    _effects.send(Effect.WorktreeActionFailed(error.toUserMessage()))
                }
        }
    }

    private val reportedHeldFailures = mutableSetOf<String>()

    /** The held prompt shows from the session object, so a chat opened after the send
     * shows it too. A held prompt that will not run is reported once, its text put back. */
    private fun showWorktree(worktree: SessionWorktree?) {
        val before = uiState.value.worktree
        uiState.update { it.copy(worktree = worktree) }
        val carried = conversation.value?.promptIds().orEmpty()
        val waiting = worktree?.waitingPrompt
        if (waiting != null && waiting.promptId !in carried) {
            echoes.update { current -> if (current.any { it.promptId == waiting.promptId }) current else current + waiting.toEcho() }
        }
        val failed = worktree?.heldPrompt?.takeIf { it.failure != null && it.promptId !in carried }
        if (failed != null && reportedHeldFailures.add(failed.promptId)) {
            echoes.update { current -> current.filterNot { it.promptId == failed.promptId } }
            uiState.update {
                if (it.inputText.isBlank() && it.attachments.isEmpty()) it.copy(inputText = failed.text) else it
            }
            viewModelScope.launch { _effects.send(Effect.HeldPromptFailed("Your message did not run: ${failed.failure}")) }
        }
        // No queue change follows a held prompt withdrawn elsewhere or a setup that ended.
        val previousWaiting = before?.waitingPrompt?.promptId
        val released = previousWaiting != null && previousWaiting != waiting?.promptId
        val setupEnded = before?.setup == SessionWorktree.Setup.Running && worktree?.setup != SessionWorktree.Setup.Running
        if ((released || setupEnded) && echoes.value.isNotEmpty()) loadPromptQueue()
        refreshTurnState()
    }

    private fun SessionWorktree.HeldPrompt.toEcho(): PromptEcho = PromptEcho(promptId, ChatItem.UserMessage(id = promptId, text = text))
}

/** The notice of a compaction that did not finish: cancelled, or failed (an error notice
 * follows). */
private const val COMPACTION_CANCELLED_NOTICE = "compaction.cancelled"

private const val PROMPT_REFUSED_MESSAGE = "The server did not run the prompt"

/** The prompt ids of every user input the conversation holds. */
private fun Conversation.promptIds(): Set<String> = buildSet {
    for (turn in turns) {
        for (item in turn.items) if (item is Item.UserMessage) addAll(item.promptIds)
    }
}
