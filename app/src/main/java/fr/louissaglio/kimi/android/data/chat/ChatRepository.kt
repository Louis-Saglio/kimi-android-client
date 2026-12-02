package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.sessions.SessionActivityStore
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/** The chat data layer's error boundary: failures come back as [Result.failure] of
 * [fr.louissaglio.kimi.android.data.DataError]. */
@Singleton
class ChatRepository @Inject constructor(
    private val chatApi: ChatApi,
    private val fileHistory: FileHistoryApi,
    private val promptQueue: PromptQueueApi,
    private val models: ModelsRepository,
    private val prefs: SessionPrefsStore,
    private val socket: SessionSocket,
    private val activity: SessionActivityStore,
) {

    suspend fun downloadFile(settings: ServerSettings, fileId: String): Result<FileDownload> =
        chatApi.downloadFile(settings, fileId)

    suspend fun downloadSessionMedia(settings: ServerSettings, sessionId: String, fileId: String): Result<FileDownload> =
        chatApi.downloadSessionMedia(settings, sessionId, fileId)

    suspend fun uploadFile(
        settings: ServerSettings,
        name: String,
        mediaType: String,
        bytes: ByteArray,
    ): Result<FileMeta> = chatApi.uploadFile(settings, name, mediaType, bytes)

    /** Reads the session's picks now: every send of the returned request carries them. */
    suspend fun newPrompt(
        settings: ServerSettings,
        sessionId: String,
        text: String,
        attachments: List<FileMeta>,
        swarmMode: Boolean,
    ): PromptRequest {
        val model = promptModel(settings, sessionId)
        return PromptRequest(
            promptId = PromptRequest.newPromptId(),
            text = text,
            attachments = attachments,
            model = model,
            thinking = promptThinking(settings, sessionId, model),
            permissionMode = promptPermissionMode(sessionId),
            swarmMode = swarmMode,
        )
    }

    /** The response only acknowledges the prompt; the message and the reply arrive over
     * the WebSocket. */
    suspend fun sendPrompt(settings: ServerSettings, sessionId: String, request: PromptRequest): Result<SentPrompt> =
        chatApi.postPrompt(settings, sessionId, request)
            .onSuccess { onSent(sessionId, it) }

    /** The server queues the posted prompt while a turn runs; `prompts:steer` then has
     * it open the next turn at once, so it is no longer queued. */
    suspend fun steer(settings: ServerSettings, sessionId: String, request: PromptRequest): Result<SentPrompt> {
        val sent = chatApi.postPrompt(settings, sessionId, request)
            .getOrElse { return Result.failure(it) }
        if (sent.status != SentPrompt.Status.Queued) return Result.success(sent).onSuccess { onSent(sessionId, it) }
        return chatApi.postSteer(settings, sessionId, sent.promptId)
            .map { sent.copy(status = SentPrompt.Status.Running) }
            .onSuccess { onSent(sessionId, it) }
    }

    /** A queued prompt still carries the picks it was posted with when it starts. */
    private fun onSent(sessionId: String, sent: SentPrompt) {
        activity.record(sessionId)
        if (sent.status != SentPrompt.Status.Refused) prefs.markPicksSent(sessionId)
    }

    private suspend fun promptModel(settings: ServerSettings, sessionId: String): String? =
        prefs.model(sessionId) ?: models.defaultModel(settings)

    /** Drops a stored effort the effective [model] does not support (e.g. after a model
     * switch); null sends no `thinking` field and the server default applies. */
    private suspend fun promptThinking(settings: ServerSettings, sessionId: String, model: String?): String? {
        val effort = prefs.effort(sessionId) ?: return null
        val supportEfforts = models.cachedSupportEfforts(settings, model) ?: return null
        return effort.takeIf { it in supportEfforts }
    }

    /** The per-prompt stamp binds the session for its remaining turns, so a stored pick
     * self-heals on every send. Null follows the server. */
    private suspend fun promptPermissionMode(sessionId: String): String? =
        prefs.permission(sessionId)

    /** Null when the session follows the server default. */
    suspend fun getSessionModel(sessionId: String): String? = prefs.model(sessionId)

    /** The value the server reports for the session. */
    fun setSessionModel(sessionId: String, model: String) = prefs.setModel(sessionId, model)

    /** The server's reports do not replace a pick until an accepted prompt carries it. */
    fun pickSessionModel(sessionId: String, model: String) = prefs.pickModel(sessionId, model)

    /** Null when the session follows the server default. */
    suspend fun getSessionEffort(sessionId: String): String? = prefs.effort(sessionId)

    /** The value the server reports for the session. */
    fun setSessionEffort(sessionId: String, effort: String) = prefs.setEffort(sessionId, effort)

    /** The server's reports do not replace a pick until an accepted prompt carries it. */
    fun pickSessionEffort(sessionId: String, effort: String) = prefs.pickEffort(sessionId, effort)

    suspend fun getUnsentPicks(sessionId: String): UnsentPicks = prefs.unsentPicks(sessionId)

    /** Null when the session follows the server. */
    suspend fun getSessionPermission(sessionId: String): String? = prefs.permission(sessionId)

    fun setSessionPermission(sessionId: String, permission: String) = prefs.setPermission(sessionId, permission)

    suspend fun getModels(settings: ServerSettings): Result<List<ServerModel>> = models.models(settings)

    /** Null when unknown: a fetch failure degrades to null instead of failing. */
    suspend fun getDefaultModel(settings: ServerSettings): String? = models.defaultModel(settings)

    suspend fun getServerConfig(settings: ServerSettings): Result<ServerConfig> = models.config(settings)

    /** Null = no gate. */
    suspend fun getModelSwitchConfirm(settings: ServerSettings): Result<SwitchConfirm?> =
        models.modelSwitchConfirm(settings)

    /** Null = no policy. */
    suspend fun getEffortSwitchConfig(settings: ServerSettings): Result<EffortSwitchConfig?> =
        models.effortSwitchConfig(settings)

    /** The teardown arrives with the conversation. A swarm member is stopped this way,
     * with its agent id: `task.stop` on its task does not stop it. */
    suspend fun cancelTurn(settings: ServerSettings, sessionId: String, agentId: String? = null): Result<Boolean> =
        chatApi.cancelTurn(settings, sessionId, agentId)

    /** The new turn arrives with the conversation. */
    suspend fun continueSession(settings: ServerSettings, sessionId: String): Result<Unit> =
        chatApi.continueSession(settings, sessionId)
            .onSuccess { activity.record(sessionId) }

    /** Like [answerQuestion] and [dismissQuestion], the pending UI clears only when the
     * `ended` `interaction` frame arrives over the WebSocket. */
    suspend fun postApprovalDecision(
        settings: ServerSettings,
        sessionId: String,
        approvalId: String,
        decision: ApprovalDecision,
    ): Result<Unit> = chatApi.postApprovalDecision(settings, sessionId, approvalId, decision)

    suspend fun answerQuestion(
        settings: ServerSettings,
        sessionId: String,
        questionId: String,
        answers: List<QuestionAnswer>,
    ): Result<Unit> = chatApi.answerQuestion(settings, sessionId, questionId, answers)

    suspend fun dismissQuestion(
        settings: ServerSettings,
        sessionId: String,
        questionId: String,
    ): Result<Unit> = chatApi.dismissQuestion(settings, sessionId, questionId)

    /** The progress arrives over the WebSocket. */
    suspend fun compact(settings: ServerSettings, sessionId: String): Result<Unit> =
        chatApi.compact(settings, sessionId)

    suspend fun getContextSummary(settings: ServerSettings, sessionId: String): Result<ContextSummary> =
        chatApi.contextSummary(settings, sessionId)

    suspend fun getPromptQueue(settings: ServerSettings, sessionId: String): Result<PromptQueue> =
        promptQueue.promptQueue(settings, sessionId)

    /** Succeeds once the prompt is out of the queue, also when it already was: 40402
     * means it started or was withdrawn elsewhere. */
    suspend fun withdrawQueuedPrompt(settings: ServerSettings, sessionId: String, promptId: String): Result<Unit> {
        val result = chatApi.abortQueuedPrompt(settings, sessionId, promptId)
        return if ((result.exceptionOrNull() as? DataError.Api)?.code == PROMPT_NOT_FOUND) Result.success(Unit) else result
    }

    /** The socket keeps the state of the few most recently left sessions only. */
    fun releaseSession(sessionId: String) = socket.release(sessionId)

    /** The replied task state is already in the session's state when this returns. */
    suspend fun sendTaskControl(
        sessionId: String,
        control: TaskControl,
        taskId: String,
        agentId: String = MAIN_AGENT_ID,
    ): Result<TaskState?> = socket.sendTaskControl(sessionId, control, agentId, taskId)

    /** Null until a frame for the task arrives in this process. */
    fun observeTask(sessionId: String, agentId: String, taskId: String): Flow<TaskState?> =
        socket.observeTask(sessionId, agentId, taskId)

    /** [sinceOffset] is the UTF-8 byte offset already held, null on the first watch;
     * [tailBytes] sizes the first chunk. */
    suspend fun watchTaskOutput(
        sessionId: String,
        taskId: String,
        sinceOffset: Long?,
        tailBytes: Int?,
        agentId: String = MAIN_AGENT_ID,
    ): Result<TaskState?> = socket.watchTask(sessionId, agentId, taskId, sinceOffset, tailBytes)

    fun unwatchTaskOutput(sessionId: String, taskId: String, agentId: String = MAIN_AGENT_ID): Boolean =
        socket.unwatchTask(sessionId, agentId, taskId)

    /** Replay-less: collect it before [watchTaskOutput]. */
    fun observeTaskOutput(sessionId: String, taskId: String, agentId: String = MAIN_AGENT_ID): Flow<TaskOutputChunk> =
        socket.observeTaskOutput(sessionId, agentId, taskId)

    /** Null while no connection is open. A new id is a connection without the previous
     * one's task watches. */
    fun observeSocketConnection(sessionId: String): Flow<Long?> = socket.observeConnection(sessionId)

    suspend fun getFileChanges(settings: ServerSettings, sessionId: String, turnNumber: Int): Result<TurnFileChanges> =
        fileHistory.getChanges(settings, sessionId, turnNumber)

    suspend fun getFileContent(
        settings: ServerSettings,
        sessionId: String,
        turnNumber: Int,
        path: String,
        phase: FilePhase,
    ): Result<FileContent?> =
        fileHistory.getContent(settings, sessionId, turnNumber, path, phase)

    /** Collecting it holds the session's connection, shared with every other
     * observer of the session; it closes a few seconds after the last one stops.
     * An [agentId] other than the main agent is received while it is observed. */
    fun observeSession(settings: ServerSettings, sessionId: String, agentId: String = MAIN_AGENT_ID): Flow<SessionState> =
        socket.observe(settings, sessionId, agentId)

    /** Only the notices that arrive while collected. */
    fun observeNotices(sessionId: String): Flow<SessionNotice> = socket.observeNotices(sessionId)

    /** Only the compactions that end while collected. */
    fun observeCompactions(sessionId: String): Flow<LiveCompaction> = socket.observeCompactions(sessionId)

    /** Holds the session's connection until cancelled, for a screen that needs it
     * (task controls) but not the session's state. */
    suspend fun holdSession(settings: ServerSettings, sessionId: String): Nothing = socket.hold(settings, sessionId)

    /** Loads [agentId]'s conversation again after a failure. */
    fun reloadSession(sessionId: String, agentId: String = MAIN_AGENT_ID) = socket.reload(sessionId, agentId)

    /** Puts the page before the first turn held of [agentId]'s conversation ahead of it,
     * in the session's state; [AgentState.loadingOlder] is set meanwhile. */
    suspend fun loadOlderTurns(settings: ServerSettings, sessionId: String, agentId: String = MAIN_AGENT_ID): Result<Unit> =
        socket.loadOlder(sessionId, agentId) { beforeOrdinal ->
            chatApi.turns(settings, sessionId, agentId, beforeOrdinal, OLDER_TURNS_PAGE_SIZE)
        }

    private companion object {
        /** The server's web client reads older turns 20 at a time. */
        const val OLDER_TURNS_PAGE_SIZE = 20
        const val PROMPT_NOT_FOUND = 40402
    }
}
