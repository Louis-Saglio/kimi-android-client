package fr.louissaglio.kimi.android.data.sessions

import java.time.Instant

data class Session(
    val id: String,
    /** The grouped list's group key. Null when the server sent none: the session then
     * joins no group. */
    val workspaceId: String?,
    /** Null when the server sent no usable title. */
    val title: String?,
    /** The workspace root. */
    val cwd: String?,
    val updatedAt: Instant,
    /** A main turn or detached background work is running. */
    val isRunning: Boolean,
    val isAwaitingInteraction: Boolean,
    /** The last turn ended interrupted (stopped, or cut by a crash or a server restart);
     * a later completed turn clears it. */
    val isLastTurnInterrupted: Boolean = false,
    /** Null for a session working in the project directory itself. */
    val worktree: SessionWorktree? = null,
)

/** The session's own git checkout, on a branch of its own, made by the server. */
data class SessionWorktree(
    val branch: String?,
    val setup: Setup,
    /** The prompt the server holds until the setup is ready: no prompt queue lists it. */
    val heldPrompt: HeldPrompt?,
) {
    /** Until the setup is ready or given up, the server holds the next prompt, refuses
     * another one (40943), and a steer would start a turn at once in the project
     * directory. */
    val setupHolds: Boolean
        get() = setup != Setup.Ready && setup != Setup.Local

    /** A held prompt with a failure is no longer held: it will not run. */
    val waitingPrompt: HeldPrompt?
        get() = heldPrompt?.takeIf { it.failure == null }

    val holdsPrompts: Boolean
        get() = setupHolds || waitingPrompt != null

    /** Only the text parts of the prompt. */
    data class HeldPrompt(val promptId: String, val text: String, val failure: String?)

    enum class Setup {
        Running, Ready, Failed, Stopped,

        /** The session gave up its worktree and works in the project directory. */
        Local,

        Unknown;

        companion object {
            fun fromWire(status: String): Setup = when (status) {
                "running" -> Running
                "ready" -> Ready
                "failed" -> Failed
                "stopped" -> Stopped
                "local" -> Local
                else -> Unknown
            }
        }
    }
}

/** [branches] is empty when [isRepository] is false. */
data class GitBranches(
    val isRepository: Boolean,
    val headBranch: String?,
    val branches: List<String>,
)

/** The REST mapping and the WebSocket patch must agree on this rule: questions count as
 * well as approvals. */
fun isAwaitingInteraction(pendingInteraction: String): Boolean = pendingInteraction != "none"

/** A cwd of "/" (basename "") still falls back to the id. */
val Session.displayName: String
    get() = displayNameFor(id, title, cwd)

fun displayNameFor(id: String, title: String?, cwd: String?): String =
    title?.takeIf { it.isNotBlank() } ?: cwd?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: id

data class SessionPage(
    val items: List<Session>,
    val hasMore: Boolean,
)

/** Has no live state flags: an archived session is never running or awaiting interaction. */
data class ArchivedSession(
    val id: String,
    /** Null when the server sent no usable title. */
    val title: String?,
    val cwd: String?,
    /** Null when the server sent none. */
    val archivedAt: Instant?,
    /** Untouched by archiving: a stale session archived today sorts low. */
    val updatedAt: Instant,
) {
    val archiveTime: Instant get() = archivedAt ?: updatedAt
}

val ArchivedSession.displayName: String
    get() = displayNameFor(id, title, cwd)

/** Unlike the main list, no disambiguation between rows sharing a basename. */
val ArchivedSession.workspaceFolder: String?
    get() = cwd?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

data class ArchivedSessionPage(
    val items: List<ArchivedSession>,
    val hasMore: Boolean,
)

/** [sessions] holds only the group's first page (5 per workspace); [total] is the
 * workspace's full matching count on the server. */
data class SessionGroup(
    val workspaceId: String,
    /** The workspace root; [workspaceId] for a group with no session to read it from. */
    val cwd: String,
    val sessions: List<Session>,
    val total: Int,
)

data class Workspace(
    val id: String,
    val root: String,
    /** May be empty; the UI then falls back to [root]. */
    val name: String,
    val lastOpenedAt: Instant,
)
