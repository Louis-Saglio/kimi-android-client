package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.sessions.Session

/** What the server keeps for one session, as the session's connection last saw it.
 * It outlives the connection: a screen opened again shows it until the next
 * subscribe replaces it. */
data class SessionState(
    val connection: Connection = Connection.Closed,
    /** Set when the session cannot be received at all; nothing is retried after it. */
    val failure: DataError? = null,
    val agents: Map<String, AgentState> = emptyMap(),
    /** In arrival order; an `ended` frame removes its entry, and so does an accepted
     * subscribe after which the server does not send it again. */
    val approvals: List<PendingApprovalRequest> = emptyList(),
    val questions: List<PendingQuestion> = emptyList(),
    /** The session object of the last `session` frame about this session; null until
     * one arrives. Frames come only on changes, so it can lag a REST read. */
    val session: Session? = null,
) {
    /** [Reconnecting] covers the time between a dropped connection and the next
     * accepted subscribe. */
    enum class Connection { Closed, Connecting, Open, Reconnecting }

    fun agent(agentId: String): AgentState = agents[agentId] ?: AgentState()
}

/** One agent of the session. Every field is null until its first frame. */
data class AgentState(
    val conversation: Conversation? = null,
    /** `turns.failed`, or an older page answered 40401: the conversation could not be
     * loaded. The next `turns` page clears it. */
    val loadFailure: DataError? = null,
    /** The page before the first held turn is being read. */
    val loadingOlder: Boolean = false,
    val status: AgentStatus? = null,
    val contextUsage: ContextUsage? = null,
    val todos: List<Todo>? = null,
    /** By task id, in first-seen order. Ended tasks stay: the server never lists them
     * again. */
    val tasks: Map<String, TaskState> = emptyMap(),
)

/** The `agent` frame. [model] and [thinking] are null when the frame names none: a
 * model-less session, or one whose model alias left the server's config, which
 * [missingModel] then names. A prompt on such a session fails until a model is
 * written. */
data class AgentStatus(
    val running: Boolean,
    val compacting: Boolean,
    val model: String?,
    val thinking: String?,
    val permissionMode: String?,
    val swarmMode: Boolean?,
    val missingModel: String?,
)

/** Context window fill of a session: used tokens out of the model's maximum. */
data class ContextUsage(
    val usedTokens: Long,
    val maxTokens: Long,
)

/** A compaction that completed while the session was received: an `item.ended` frame,
 * never a page. A failed one is not one. */
data class LiveCompaction(val agentId: String, val compaction: Item.Compaction)

/** A live warning or error the server sends outside any turn (`notice`). */
data class SessionNotice(
    val agentId: String,
    val level: Level,
    val title: String,
    val detail: String? = null,
    val code: String? = null,
) {
    enum class Level { Info, Warning, Error }
}
