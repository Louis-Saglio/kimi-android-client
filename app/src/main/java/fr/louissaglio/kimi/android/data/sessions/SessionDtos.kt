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
) {
    val root: String? get() = workspaceRoot ?: cwd
}

@Serializable
data class SessionArchiveData(
    val archived: Boolean = false,
)

@Serializable
data class SessionDeleteData(
    val deleted: Boolean = false,
)

/** An idle session, with no lock to evict, also answers true. */
@Serializable
data class SessionTakeoverData(
    @SerialName("taken_over") val takenOver: Boolean = false,
)

internal fun SessionDto.toDomain(): Session = Session(
    id = id,
    title = title?.takeIf { it.isNotBlank() },
    cwd = root,
    updatedAt = runCatching { Instant.parse(updatedAt) }.getOrDefault(Instant.EPOCH),
    isRunning = activity != "idle",
    isAwaitingInteraction = isAwaitingInteraction(pendingInteraction),
    isLastTurnInterrupted = lastTurnOutcome == "interrupted",
)

internal fun SessionDto.toArchivedDomain(): ArchivedSession = ArchivedSession(
    id = id,
    title = title?.takeIf { it.isNotBlank() },
    cwd = root,
    archivedAt = archivedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
    updatedAt = runCatching { Instant.parse(updatedAt) }.getOrDefault(Instant.EPOCH),
)

// GET /api/v2/sessions?view=by_workspace. Not shared with the v1 DTOs: v2 sends epoch-ms
// timestamps and explicit nulls for unset fields.

@Serializable
data class SessionGroupListData(
    val groups: List<SessionGroupDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("next_page_token") val nextPageToken: String? = null,
    val total: Int = 0,
)

@Serializable
data class SessionGroupDto(
    val workspace: SessionV2WorkspaceDto,
    val sessions: List<SessionV2Dto> = emptyList(),
    /** The workspace's full session count; [sessions] holds only the first page. */
    val total: Int = 0,
)

@Serializable
data class SessionV2Dto(
    val id: String,
    val workspace: SessionV2WorkspaceDto,
    val meta: SessionV2MetaDto = SessionV2MetaDto(),
    val activity: SessionV2ActivityDto = SessionV2ActivityDto(),
)

@Serializable
data class SessionV2WorkspaceDto(
    val id: String,
    val cwd: String,
)

@Serializable
data class SessionV2MetaDto(
    val title: String? = null,
    /** Epoch milliseconds. */
    @SerialName("updated_at") val updatedAt: Long = 0,
)

@Serializable
data class SessionV2ActivityDto(
    /** "idle" | "running" | "approval" | "question". */
    val status: String = "idle",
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
