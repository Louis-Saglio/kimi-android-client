package fr.louissaglio.kimi.android.data.sessions

import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// docs/server-api.md → Sessions. Only the fields the app reads are declared.

@Serializable
data class SessionListData(
    val items: List<SessionDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class SessionDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String? = null,
    /** The project root. Optional in the wire schema, where [cwd] still mirrors it. */
    @SerialName("workspace_root") val workspaceRoot: String? = null,
    val cwd: String? = null,
    val title: String? = null,
    @SerialName("updated_at") val updatedAt: String = "",
    /** "idle" | "turn" | "background": background is detached work after the main turn. */
    val activity: String = "idle",
    /** "none" | "approval" | "question"; absent on some cold sessions. */
    @SerialName("pending_interaction") val pendingInteraction: String = "none",
    /** "completed" | "interrupted" | "failed"; null before the first ended turn. */
    @SerialName("last_turn_outcome") val lastTurnOutcome: String? = null,
    val archived: Boolean = false,
    /** Null on sessions that are not archived. */
    @SerialName("archived_at") val archivedAt: String? = null,
    /** Null on a session that never had a worktree. */
    val worktree: WorktreeDto? = null,
) {
    val root: String? get() = workspaceRoot ?: cwd
}

@Serializable
data class WorktreeDto(
    /** Null until the setup's create step made the branch. */
    val branch: String? = null,
    val path: String? = null,
    val setup: WorktreeSetupDto = WorktreeSetupDto(),
    /** The prompt sent while the setup runs; the server starts it once the setup is ready. */
    @SerialName("held_prompt") val heldPrompt: HeldPromptDto? = null,
)

@Serializable
data class WorktreeSetupDto(
    val status: String = "",
    val steps: List<WorktreeStepDto> = emptyList(),
    val failure: WorktreeFailureDto? = null,
)

@Serializable
data class WorktreeStepDto(
    val kind: String = "",
    val state: String = "",
    val ref: String? = null,
    val output: String? = null,
)

@Serializable
data class WorktreeFailureDto(
    val kind: String = "",
    @SerialName("remote_ref") val remoteRef: String? = null,
    @SerialName("conflict_files") val conflictFiles: List<String> = emptyList(),
    @SerialName("timeout_seconds") val timeoutSeconds: Int? = null,
)

@Serializable
data class HeldPromptDto(
    @SerialName("prompt_id") val promptId: String,
    val content: List<HeldPromptPartDto> = emptyList(),
    /** Set when the server could not start the prompt once released; it stays until the
     * next prompt. */
    val failure: HeldPromptFailureDto? = null,
)

@Serializable
data class HeldPromptPartDto(
    val type: String = "",
    val text: String? = null,
)

@Serializable
data class HeldPromptFailureDto(
    val msg: String? = null,
)

@Serializable
data class GitBranchesDto(
    @SerialName("is_repo") val isRepo: Boolean = false,
    @SerialName("head_branch") val headBranch: String? = null,
    val branches: List<GitBranchDto> = emptyList(),
)

@Serializable
data class GitBranchDto(
    val name: String,
)

@Serializable
data class SessionArchiveData(
    val archived: Boolean = false,
)

/** [worktree] is null unless the delete asked to remove a worktree the server knows. */
@Serializable
data class SessionDeleteData(
    val worktree: WorktreeRemovalDto? = null,
)

@Serializable
data class WorktreeRemovalDto(
    /** "removed" | "kept_in_use" | "missing" | "failed". */
    val outcome: String = "",
    @SerialName("branch_deleted") val branchDeleted: Boolean = false,
    @SerialName("other_sessions") val otherSessions: Int = 0,
    val output: String? = null,
)

/** Null for an outcome the app does not know. */
internal fun WorktreeRemovalDto.toDomain(): WorktreeRemoval? = when (outcome) {
    "removed" -> WorktreeRemoval.Removed(branchDeleted)
    "kept_in_use" -> WorktreeRemoval.KeptInUse(otherSessions)
    "missing" -> WorktreeRemoval.Missing
    "failed" -> WorktreeRemoval.Failed(output?.takeIf(String::isNotBlank))
    else -> null
}

/** An idle session, with no lock to evict, also answers true. */
@Serializable
data class SessionTakeoverData(
    @SerialName("taken_over") val takenOver: Boolean = false,
)

internal fun SessionDto.toDomain(): Session = Session(
    id = id,
    workspaceId = workspaceId,
    title = title?.takeIf { it.isNotBlank() },
    cwd = root,
    updatedAt = runCatching { Instant.parse(updatedAt) }.getOrDefault(Instant.EPOCH),
    isRunning = activity != "idle",
    isAwaitingInteraction = isAwaitingInteraction(pendingInteraction),
    isLastTurnInterrupted = lastTurnOutcome == "interrupted",
    worktree = worktree?.toDomain(),
)

private fun WorktreeDto.toDomain(): SessionWorktree = SessionWorktree(
    branch = branch?.takeIf { it.isNotBlank() },
    path = path?.takeIf { it.isNotBlank() },
    setup = SessionWorktree.Setup.fromWire(setup.status),
    step = (setup.steps.lastOrNull { it.state in CURRENT_STEP_STATES } ?: setup.steps.firstOrNull { it.state == "pending" })
        ?.let { step ->
            SessionWorktree.SetupStep(
                kind = SessionWorktree.SetupStep.Kind.fromWire(step.kind),
                ref = step.ref?.takeIf(String::isNotBlank),
                output = step.output?.takeIf(String::isNotBlank),
            )
        },
    failure = setup.failure?.let { failure ->
        SessionWorktree.SetupFailure(
            kind = SessionWorktree.SetupFailure.Kind.fromWire(failure.kind),
            remoteRef = failure.remoteRef?.takeIf(String::isNotBlank),
            conflictFiles = failure.conflictFiles,
            timeoutSeconds = failure.timeoutSeconds,
        )
    },
    heldPrompt = heldPrompt?.let { held ->
        SessionWorktree.HeldPrompt(
            promptId = held.promptId,
            text = held.content.filter { it.type == "text" }.mapNotNull(HeldPromptPartDto::text).joinToString("\n"),
            failure = held.failure?.let { it.msg?.takeIf(String::isNotBlank) ?: "The prompt could not be sent" },
        )
    },
)

/** The states of the step a setup is at or ended on. */
private val CURRENT_STEP_STATES = setOf("running", "failed", "stopped")

internal fun SessionDto.toArchivedDomain(): ArchivedSession = ArchivedSession(
    id = id,
    title = title?.takeIf { it.isNotBlank() },
    cwd = root,
    archivedAt = archivedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
    updatedAt = runCatching { Instant.parse(updatedAt) }.getOrDefault(Instant.EPOCH),
)

/** The grouped list (`view=by_workspace`): [total] counts groups, not sessions. */
@Serializable
data class SessionGroupListData(
    val groups: List<SessionGroupDto> = emptyList(),
    val total: Int = 0,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("next_page_token") val nextPageToken: String? = null,
)

@Serializable
data class SessionGroupDto(
    @SerialName("workspace_id") val workspaceId: String,
    val sessions: List<SessionDto> = emptyList(),
    /** The workspace's full session count; [sessions] holds only the first page. */
    val total: Int = 0,
)

@Serializable
data class WorkspaceListData(
    val items: List<WorkspaceDto> = emptyList(),
)

@Serializable
data class WorkspaceDto(
    val id: String,
    val root: String,
    val name: String = "",
    @SerialName("last_opened_at") val lastOpenedAt: String = "",
)

// The sessions-list WebSocket: docs/server-api.md → WebSocket → Global events. Every
// frame is flat; [kind] is set on `invalidated` frames only.

@Serializable
data class SessionListWsFrame(
    val type: String = "",
    /** "created" | "updated" | "archived" | "restored" | "deleted". */
    val change: String? = null,
    val session: SessionDto? = null,
    /** "models" | "plugins". */
    val kind: String? = null,
)
