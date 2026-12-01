package fr.louissaglio.kimi.android.data.sessions

import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// DTOs for GET /api/v1/sessions (docs/server-api.md). Unknown fields are ignored
// (Json { ignoreUnknownKeys = true }); only what the app consumes is declared.

@Serializable
data class SessionListData(
    val items: List<SessionDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class SessionDto(
    val id: String,
    val title: String? = null,
    @SerialName("updated_at") val updatedAt: String = "",
    val busy: Boolean = false,
    /** Server runtime state: "none" | "approval" | "question" (docs/server-api.md). */
    @SerialName("pending_interaction") val pendingInteraction: String = "none",
    /** "completed" | "cancelled"; absent on sessions that never ran a turn
     * (docs/server-api.md). "cancelled" lights the row's interrupted badge. */
    @SerialName("last_turn_reason") val lastTurnReason: String? = null,
    val archived: Boolean = false,
    /** Set while archived, cleared on restore; absent on never-archived sessions
     * (docs/server-api.md). Only the archived-sessions screen reads it: the domain
     * Session drops it. */
    @SerialName("archived_at") val archivedAt: String? = null,
    val metadata: SessionMetadataDto? = null,
)

/** `POST /api/v1/sessions/{id}:archive` answer (docs/server-api.md). */
@Serializable
data class SessionArchiveData(
    val archived: Boolean = false,
)

/** `POST /api/v1/sessions/{id}:delete` answer (docs/server-api.md). */
@Serializable
data class SessionDeleteData(
    val deleted: Boolean = false,
)

/** `POST /api/v1/sessions/{id}:takeover` answer: true when the
 * lock was evicted — a no-op idle session also answers true. */
@Serializable
data class SessionTakeoverData(
    @SerialName("taken_over") val takenOver: Boolean = false,
)

@Serializable
data class SessionMetadataDto(
    val cwd: String? = null,
)

// Package-level (not on SessionsRepository) so SessionListSocket maps the
// event.session.created payload's session — the same wire shape — without a second
// mapping.
internal fun SessionDto.toDomain(): Session = Session(
    id = id,
    title = title?.takeIf { it.isNotBlank() },
    cwd = metadata?.cwd,
    updatedAt = runCatching { Instant.parse(updatedAt) }.getOrDefault(Instant.EPOCH),
    isRunning = busy,
    isAwaitingInteraction = isAwaitingInteraction(pendingInteraction),
    isLastTurnInterrupted = lastTurnReason == "cancelled",
)

// The archived screen's mapping: same title/cwd rules as [toDomain], plus
// the archive stamp the live list drops. A malformed archived_at reads as absent (the
// row falls back to updated_at), like the updated_at parse's EPOCH fallback.
internal fun SessionDto.toArchivedDomain(): ArchivedSession = ArchivedSession(
    id = id,
    title = title?.takeIf { it.isNotBlank() },
    cwd = metadata?.cwd,
    archivedAt = archivedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
    updatedAt = runCatching { Instant.parse(updatedAt) }.getOrDefault(Instant.EPOCH),
)

// DTOs for GET /api/v2/sessions?view=by_workspace (docs/server-api.md).
// v2 differs from v1 wire-wise: epoch-ms timestamps and present-but-null unset fields,
// so these are deliberately not shared with the v1 DTOs above.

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
    /** The workspace's full session count server-side — [sessions] holds only the first page. */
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
    /** Epoch milliseconds, unlike v1's ISO strings. */
    @SerialName("updated_at") val updatedAt: Long = 0,
)

@Serializable
data class SessionV2ActivityDto(
    /** "idle" | "running" | "approval" | "question" (docs/server-api.md). */
    val status: String = "idle",
)

// DTOs for GET /api/v1/workspaces (docs/server-api.md); same conventions as above.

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

// DTOs for the sessions-list WebSocket (docs/server-api.md). Only the
// consumed event types plus the foreign-session filter key are declared; everything
// else on the envelope is ignored.

@Serializable
data class SessionListWsFrame(
    val type: String = "",
    // The emitting session, on event frames only. The per-session pushes reach every
    // connection, so the socket drops any frame whose sessionId is not in the set of
    // loaded ids it observes.
    @SerialName("session_id") val sessionId: String? = null,
    val payload: JsonObject? = null,
)

/** `payload` of the `server_hello` frame (docs/server-api.md, WebSocket); only
 * `heartbeat_ms` is consumed — the stall watchdog's idle threshold is 3× it. */
@Serializable
data class ServerHelloPayload(
    @SerialName("heartbeat_ms") val heartbeatMs: Long? = null,
)

@Serializable
data class WorkChangedPayload(
    val busy: Boolean = false,
    /** Server runtime state: "none" | "approval" | "question" (docs/server-api.md). */
    @SerialName("pending_interaction") val pendingInteraction: String = "none",
    /** Present on the idle frame at turn end: "completed" | "cancelled" (docs/server-api.md). */
    @SerialName("last_turn_reason") val lastTurnReason: String? = null,
)

/** `session.meta.updated`: a partial patch. The changed fields ride in `patch`
 * (`{"patch":{"lastPrompt":"…"}}` on every prompt); a title at the top level is
 * also accepted. A frame without a title leaves the row's title alone — the web
 * client's rule. */
@Serializable
data class SessionMetaUpdatedPayload(
    val title: String? = null,
    val patch: SessionMetaPatch? = null,
) {
    /** The new title, or null when this frame does not change it. */
    val newTitle: String? get() = (patch?.title ?: title)?.takeIf(String::isNotBlank)
}

@Serializable
data class SessionMetaPatch(
    val title: String? = null,
)

/** `event.session.archived`: a global frame — the envelope `session_id` is
 * the `__global__` watermark, so the archived id is read from the payload's camelCase
 * `sessionId`. No default: a payload without it fails to decode and is dropped. */
@Serializable
data class SessionArchivedPayload(
    val sessionId: String,
)

/** `event.session.deleted`: same global frame shape as the
 * archived sibling, so the deleted id is read from the payload's camelCase
 * `sessionId`. No default: a payload without it fails to decode and is dropped. */
@Serializable
data class SessionDeletedPayload(
    val sessionId: String,
)

/** `event.session.created`: broadcast on the new
 * session's own stream (the envelope `session_id` is the created session, NOT the
 * `__global__` watermark). The nested session rides in the snake_case REST shape, so
 * the plain [SessionDto] parses it. No default: a payload without it fails to decode
 * and is dropped. */
@Serializable
data class SessionCreatedPayload(
    val session: SessionDto,
)
