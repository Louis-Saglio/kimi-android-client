package fr.louissaglio.kimi.android.data.chat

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
    private val transcriptSync: TranscriptSyncApi,
    private val models: ModelsRepository,
    private val prefs: SessionPrefsStore,
    private val socket: SessionSocket,
    private val activity: SessionActivityStore,
) {

    /** Messages come back oldest-first; the wire order is newest-first. A null [beforeId]
     * fetches the newest page. */
    suspend fun getMessages(settings: ServerSettings, sessionId: String, beforeId: String? = null): Result<MessagePage> =
        chatApi.messages(settings, sessionId, beforeId)

    /** A null [beforeTurn] fetches the newest page. */
    suspend fun getTranscript(
        settings: ServerSettings,
        sessionId: String,
        agentId: String,
        beforeTurn: String?,
        pageSize: Int,
    ): Result<TranscriptPage> = chatApi.transcript(settings, sessionId, agentId, beforeTurn, pageSize)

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

    /** The response only acknowledges the prompt; the message and the reply arrive over
     * the WebSocket. The returned prompt id is also the user message's id. */
    suspend fun sendPrompt(
        settings: ServerSettings,
        sessionId: String,
        text: String,
        attachments: List<FileMeta> = emptyList(),
        swarmMode: Boolean = false,
    ): Result<String> {
        val model = promptModel(settings, sessionId)
        return chatApi.postPrompt(
            settings,
            sessionId,
            text,
            attachments,
            model,
            promptThinking(settings, sessionId, model),
            promptPermissionMode(sessionId),
            swarmMode,
        )
            .onSuccess { activity.record(sessionId) }
    }

    /** The server queues the posted prompt while a turn runs; `prompts:steer` then injects
     * it into that turn. */
    suspend fun steer(
        settings: ServerSettings,
        sessionId: String,
        text: String,
        attachments: List<FileMeta> = emptyList(),
        swarmMode: Boolean = false,
    ): Result<String> {
        val model = promptModel(settings, sessionId)
        val promptId = chatApi.postPrompt(
            settings,
            sessionId,
            text,
            attachments,
            model,
            promptThinking(settings, sessionId, model),
            promptPermissionMode(sessionId),
            swarmMode,
        )
            .getOrElse { return Result.failure(it) }
        return chatApi.postSteer(settings, sessionId, promptId)
            .map { promptId }
            .onSuccess { activity.record(sessionId) }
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

    suspend fun setSessionModel(sessionId: String, model: String) = prefs.setModel(sessionId, model)

    /** Null when the session follows the server default. */
    suspend fun getSessionEffort(sessionId: String): String? = prefs.effort(sessionId)

    suspend fun setSessionEffort(sessionId: String, effort: String) = prefs.setEffort(sessionId, effort)

    /** Null when the session follows the server. */
    suspend fun getSessionPermission(sessionId: String): String? = prefs.permission(sessionId)

    suspend fun setSessionPermission(sessionId: String, permission: String) = prefs.setPermission(sessionId, permission)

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

    /** The teardown arrives over the WebSocket. */
    suspend fun abortPrompt(settings: ServerSettings, sessionId: String): Result<Unit> =
        chatApi.abortPrompt(settings, sessionId)

    /** Like [answerQuestion] and [dismissQuestion], the pending UI clears only when the
     * `ended` `interaction` frame arrives over the WebSocket. */
    suspend fun postApprovalDecision(
        settings: ServerSettings,
        sessionId: String,
        approvalId: String,
        approved: Boolean,
    ): Result<Unit> = chatApi.postApprovalDecision(settings, sessionId, approvalId, approved)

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

    /** The progress arrives as `compaction` transcript markers over the WebSocket. */
    suspend fun compact(settings: ServerSettings, sessionId: String): Result<Unit> =
        chatApi.compact(settings, sessionId)

    suspend fun getPromptQueue(settings: ServerSettings, sessionId: String): Result<PromptQueue> =
        transcriptSync.promptQueue(settings, sessionId)

    /** Whether [agentId]'s op journal still covers every batch after [sinceSeq]. */
    suspend fun getTranscriptCatchUp(
        settings: ServerSettings,
        sessionId: String,
        agentId: String,
        sinceSeq: Long,
    ): Result<TranscriptCatchUp> = transcriptSync.catchUp(settings, sessionId, agentId, sinceSeq)

    /** The page's `seq` becomes the resume watermark the next `subscribe_v2` sends. */
    fun seedTranscript(sessionId: String, page: TranscriptPage) = socket.seedTranscript(sessionId, page)

    fun transcriptWatermark(sessionId: String, agentId: String): Long? = socket.watermark(sessionId, agentId)

    /** The socket keeps the state of the few most recently left sessions only. */
    fun releaseSession(sessionId: String) = socket.release(sessionId)

    /** The replied task state has already been emitted as a [SessionEvent.TaskUpdated]. */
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

    suspend fun getFileChanges(settings: ServerSettings, sessionId: String, turnId: Int): Result<TurnFileChanges> =
        fileHistory.getChanges(settings, sessionId, turnId)

    suspend fun getFileContent(
        settings: ServerSettings,
        sessionId: String,
        turnId: Int,
        path: String,
        phase: FilePhase,
    ): Result<FileContent?> =
        fileHistory.getContent(settings, sessionId, turnId, path, phase)

    /** Cancelling the collection closes the socket. On a drop it reconnects with backoff
     * and re-subscribes with the resume watermarks so the server replays the missed
     * batches; [SocketEvent.Reconnected] lets the collector verify the journal covered them. */
    fun observeSession(settings: ServerSettings, sessionId: String): Flow<SocketEvent> =
        socket.observe(settings, sessionId)
}
