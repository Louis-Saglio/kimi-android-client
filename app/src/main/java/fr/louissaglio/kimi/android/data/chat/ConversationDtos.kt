package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// The conversation frames of the session socket (docs/server-api.md → Conversation).
// Every field is optional: one undecodable frame is dropped alone.

/** A turn, with or without its items (`turns` pages carry them, `turn.started` and
 * `turn.ended` do not). */
@Serializable
data class TurnDto(
    @SerialName("turn_id") val turnId: String = "",
    val ordinal: Int = 0,
    val status: String = "",
    val outcome: String? = null,
    @SerialName("end_reason") val endReason: String? = null,
    val error: TurnErrorDto? = null,
    val retry: TurnRetryDto? = null,
    @SerialName("turn_number") val turnNumber: Int? = null,
    @SerialName("started_at") val startedAt: String? = null,
    val steps: List<TurnStepDto> = emptyList(),
    // Decoded one by one: an item that does not decode drops alone.
    val items: List<JsonElement> = emptyList(),
    val continuation: String? = null,
)

@Serializable
data class TurnErrorDto(
    val code: String? = null,
    val message: String? = null,
)

@Serializable
data class TurnRetryDto(
    val attempt: Int = 0,
    @SerialName("next_attempt") val nextAttempt: Int = 0,
    @SerialName("max_attempts") val maxAttempts: Int = 0,
    val error: TurnErrorDto? = null,
)

@Serializable
data class TurnStepDto(
    val index: Int = 0,
    val outcome: String? = null,
)

/**
 * An item, flat: each `type` fills only its own fields. It is also the shape of an
 * `item.updated` frame's `set`, where an absent field is one the frame does not set.
 * [output] is text on every captured call; any other JSON value is pretty-printed.
 */
@Serializable
data class ItemDto(
    val type: String? = null,
    @SerialName("item_id") val itemId: String? = null,
    val status: String? = null,
    val outcome: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("prompt_ids") val promptIds: List<String>? = null,
    val origin: ItemOriginDto? = null,
    val text: String? = null,
    val attachments: List<UserAttachmentDto>? = null,
    val skills: List<UserSkillDto>? = null,
    val name: String? = null,
    val stage: String? = null,
    val input: JsonElement? = null,
    @SerialName("input_text") val inputText: String? = null,
    val output: JsonElement? = null,
    // A tool call's is its result text; a failed compaction's is an object with `message`.
    val error: JsonElement? = null,
    // Its shape varies by kind: decoded on its own, so a drifted one drops alone.
    val display: JsonObject? = null,
    val media: List<ItemMediaDto>? = null,
    @SerialName("task_id") val taskId: String? = null,
    @SerialName("interaction_id") val interactionId: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("agent_refs") val agentRefs: List<AgentRefDto>? = null,
    val kind: String? = null,
    val trigger: String? = null,
    val summary: String? = null,
    @SerialName("tokens_before") val tokensBefore: Long? = null,
    @SerialName("tokens_after") val tokensAfter: Long? = null,
    @SerialName("compacted_count") val compactedCount: Int? = null,
)

@Serializable
data class AgentRefDto(
    @SerialName("agent_id") val agentId: String = "",
    val role: String = "",
    @SerialName("swarm_index") val swarmIndex: Int? = null,
    @SerialName("task_id") val taskId: String? = null,
)

@Serializable
data class ItemOriginDto(
    val kind: String = "",
)

/** A `user_message` attachment: kind `file` or `image`, both stored in the session's
 * media. */
@Serializable
data class UserAttachmentDto(
    val kind: String = "",
    @SerialName("file_id") val fileId: String? = null,
    val name: String? = null,
    @SerialName("media_type") val mediaType: String? = null,
    val size: Long = 0,
)

/** A skill the prompt activated; the server strips its instructions from the text. */
@Serializable
data class UserSkillDto(
    val name: String = "",
    val args: String? = null,
)

@Serializable
data class ItemMediaDto(
    val kind: String = "",
    @SerialName("file_id") val fileId: String? = null,
)

/** The `data` of `GET .../agents/{agent_id}/turns`. */
@Serializable
data class TurnsPageDto(
    val turns: List<TurnDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class TurnsFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    val turns: List<TurnDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

/** `turn.started`, `turn.ended` and `turn.updated`. */
@Serializable
data class TurnFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    val turn: TurnDto? = null,
    @SerialName("turn_id") val turnId: String? = null,
    val step: TurnStepDto? = null,
    val retry: TurnRetryDto? = null,
)

/** `item.started`, `item.ended`, `item.updated`, `item.delta` and `item.removed`. */
@Serializable
data class ItemFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    @SerialName("turn_id") val turnId: String = "",
    val item: JsonObject? = null,
    @SerialName("item_id") val itemId: String? = null,
    val set: ItemDto? = null,
    val field: String? = null,
    val delta: String? = null,
)

@Serializable
data class TurnsRemovedFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    @SerialName("turn_ids") val turnIds: List<String> = emptyList(),
)

@Serializable
data class TurnsFailedFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    val code: Int = 0,
    val msg: String? = null,
)

@Serializable
data class NoticeFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    val level: String = "",
    val title: String = "",
    val detail: String? = null,
    val code: String? = null,
)
