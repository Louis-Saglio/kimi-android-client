package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Only what the app consumes is declared; unknown fields are ignored.

@Serializable
data class MessageListData(
    val items: List<MessageDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class MessageDto(
    // Absent on the steered user message of a steer echo and on the compaction summary.
    val id: String? = null,
    val role: String = "",
    val content: List<ContentPartDto> = emptyList(),
    // ISO-8601; absent on splice echoes.
    @SerialName("created_at") val createdAt: String? = null,
    // History puts the origin under metadata, the context.spliced echo at top level.
    val metadata: MessageMetadataDto? = null,
    val origin: MessageOriginDto? = null,
) {
    val originKind: String? get() = metadata?.origin?.kind ?: origin?.kind

    val originAttachments: List<OriginAttachmentDto>? get() = metadata?.origin?.attachments ?: origin?.attachments
}

@Serializable
data class MessageMetadataDto(
    val origin: MessageOriginDto? = null,
)

@Serializable
data class MessageOriginDto(
    val kind: String = "",
    val attachments: List<OriginAttachmentDto>? = null,
)

/** [path] is server-local: never displayed, only mined for the file id of an upload's
 * `<sessionDir>/attachments/<fileId>-<name>` copy. */
@Serializable
data class OriginAttachmentDto(
    val name: String = "",
    val mediaType: String = "",
    val size: Long = 0,
    val path: String = "",
)

/** Flat part shape: each `type` fills only its own fields, the rest stay null. */
@Serializable
data class ContentPartDto(
    val type: String = "",
    val text: String? = null,
    val thinking: String? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @SerialName("tool_name") val toolName: String? = null,
    val input: JsonObject? = null,
    val output: JsonElement? = null,
    @SerialName("is_error") val isError: Boolean? = null,
    val source: MediaSourceDto? = null,
    val name: String? = null,
)

@Serializable
data class MediaSourceDto(
    val kind: String = "",
    @SerialName("media_type") val mediaType: String? = null,
    val data: String? = null,
    val url: String? = null,
    @SerialName("file_id") val fileId: String? = null,
)

@Serializable
data class ConfigData(
    @SerialName("default_model") val defaultModel: String? = null,
    @SerialName("default_permission_mode") val defaultPermissionMode: String? = null,
    val thinking: ThinkingConfigDto? = null,
    val providers: Map<String, ProviderDto> = emptyMap(),
    // Keyed by alias; client-config rules match the upstream `model` id, not the alias.
    val models: Map<String, ConfigModelDto> = emptyMap(),
)

@Serializable
data class ConfigModelDto(
    val model: String? = null,
)

@Serializable
data class ThinkingConfigDto(
    val effort: String? = null,
)

@Serializable
data class ProviderDto(
    val type: String = "",
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("has_api_key") val hasApiKey: Boolean = false,
)

@Serializable
data class ModelListData(
    val items: List<ModelDto> = emptyList(),
)

@Serializable
data class ModelDto(
    val provider: String = "",
    val model: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("max_context_size") val maxContextSize: Long = 0,
    // Null on models without thinking-effort levels.
    @SerialName("support_efforts") val supportEfforts: List<String>? = null,
    @SerialName("default_effort") val defaultEffort: String? = null,
    val upgrade: ModelUpgradeDto? = null,
)

@Serializable
data class ModelUpgradeDto(
    val model: String = "",
    @SerialName("migration_markdown") val migrationMarkdown: String = "",
    @SerialName("retirement_at") val retirementAt: String? = null,
)

@Serializable
data class PromptData(
    @SerialName("prompt_id") val promptId: String = "",
)

@Serializable
data class FileUploadData(
    val id: String = "",
    val name: String = "",
    @SerialName("media_type") val mediaType: String = "",
    val size: Long = 0,
)

/** The flat state frames (`agent`, `usage`, `interaction`, `task`…) carry their fields
 * beside `type` and no `payload`. */
@Serializable
data class WsFrame(
    val type: String = "",
    // Null on control frames.
    @SerialName("session_id") val sessionId: String? = null,
    // An `ack` echoes the subscribe_v2 frame's `id`.
    val id: String? = null,
    val code: Int = 0,
    val msg: String? = null,
    val payload: JsonObject? = null,
)

/** Sent before the subscribe ack and on every change; it replaces the client copy
 * wholesale. [status] stays `running` while background work keeps the agent busy.
 * [model] and [thinking] are null on a model-less session. */
@Serializable
data class AgentStateFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    val status: String? = null,
    val model: String? = null,
    val thinking: String? = null,
    @SerialName("permission_mode") val permissionMode: String? = null,
    @SerialName("swarm_mode") val swarmMode: Boolean? = null,
)

/** A null [busy] means unreadable, not idle: a drifted frame must not end a running
 * compaction. */
@Serializable
data class ChatWorkChangedPayload(
    val busy: Boolean? = null,
)

/** A null or `0` [maxContextTokens] means an unknown limit. */
@Serializable
data class UsageFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    @SerialName("context_tokens") val contextTokens: Long? = null,
    @SerialName("max_context_tokens") val maxContextTokens: Long? = null,
)

/** The full list: it replaces the client's list wholesale, and `[]` clears it. */
@Serializable
data class TodoFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    val items: List<TodoItemDto> = emptyList(),
)

@Serializable
data class TodoItemDto(
    val title: String? = null,
    val status: String? = null,
)

/** The body of a `task` frame, a `task.list` entry or a task control reply's `task`.
 * The timestamps are ISO-8601 strings; [JsonPrimitive] keeps epoch millis decodable. */
@Serializable
data class TaskStateDto(
    @SerialName("task_id") val taskId: String = "",
    val kind: String = "",
    val status: String = "",
    val outcome: String? = null,
    val phase: String? = null,
    val detached: Boolean = false,
    val description: String? = null,
    @SerialName("child_agent_id") val childAgentId: String? = null,
    @SerialName("parent_tool_call_id") val parentToolCallId: String? = null,
    @SerialName("swarm_index") val swarmIndex: Int? = null,
    val command: String? = null,
    @SerialName("started_at") val startedAt: JsonPrimitive? = null,
    @SerialName("ended_at") val endedAt: JsonPrimitive? = null,
    @SerialName("result_summary") val resultSummary: String? = null,
    val error: String? = null,
    @SerialName("state_reason") val stateReason: String? = null,
    val model: String? = null,
    val thinking: String? = null,
)

/** The task's state is decoded from the same frame text as a [TaskStateDto]. */
@Serializable
data class TaskFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
)

/** Running tasks only; re-sent on every reconnect, before the subscribe ack. */
@Serializable
data class TaskListFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    val tasks: List<TaskStateDto> = emptyList(),
)

/** Sent only to a connection that sent `task.watch`. [offset] counts UTF-8 bytes. */
@Serializable
data class TaskOutputFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    @SerialName("task_id") val taskId: String,
    val offset: Long,
    val text: String = "",
)

/** [task] is the state after the control; some errors, such as `40933`, carry it too. */
@Serializable
data class TaskControlResponse(
    @SerialName("request_id") val requestId: String? = null,
    val code: Int = 0,
    val msg: String? = null,
    val task: TaskStateDto? = null,
)

/** Re-sent for every still-pending interaction after each accepted `subscribe_v2`.
 * [request] stays raw: its shape depends on [kind]. */
@Serializable
data class InteractionFrame(
    @SerialName("agent_id") val agentId: String = MAIN_AGENT_ID,
    @SerialName("interaction_id") val interactionId: String = "",
    val status: String = "",
    val outcome: String? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    val kind: String = "",
    val request: JsonObject? = null,
)

/** Snake_case, unlike the transcript's camelCase [TranscriptApprovalRequestDto].
 * Without [toolInputDisplay] the card falls back to [action]. */
@Serializable
data class ApprovalInteractionRequestDto(
    @SerialName("tool_name") val toolName: String = "",
    val action: String = "",
    @SerialName("tool_input_display") val toolInputDisplay: ToolInputDisplayDto? = null,
)

/** An unknown session is acked with `code:0` and its id in [notFound]. */
@Serializable
data class AckPayload(
    val accepted: List<String> = emptyList(),
    @SerialName("not_found") val notFound: List<String> = emptyList(),
)

@Serializable
data class ServerHelloPayload(
    @SerialName("heartbeat_ms") val heartbeatMs: Long? = null,
)

/** Also the shape of a tool frame's `display`. [plan] and [path] come with kind
 * `plan_review`; [agentName], [prompt] and [background] with kind `agent_call`. */
@Serializable
data class ToolInputDisplayDto(
    val kind: String = "",
    val command: String? = null,
    @SerialName("agent_name") val agentName: String? = null,
    val prompt: String? = null,
    val background: Boolean = false,
    val plan: String? = null,
    val path: String? = null,
)

/** On the `interaction` frame [toolCallId] is absent: only the transcript entity's
 * request carries it. Neither names the asking agent; the frame's `agent_id` does. */
@Serializable
data class QuestionRequestDto(
    @SerialName("tool_call_id") val toolCallId: String = "",
    val questions: List<QuestionItemDto> = emptyList(),
)

@Serializable
data class QuestionItemDto(
    val id: String = "",
    val question: String = "",
    val header: String = "",
    val options: List<QuestionOptionDto> = emptyList(),
    @SerialName("allow_other") val allowOther: Boolean = false,
    @SerialName("multi_select") val multiSelect: Boolean = false,
)

@Serializable
data class QuestionOptionDto(
    val id: String = "",
    val label: String = "",
    val description: String? = null,
)

// GET /api/v1/sessions/{id}/transcript: a cold session omits the warm-only fields, so
// everything outside the core key set is optional.

@Serializable
data class TranscriptData(
    @SerialName("agent_id") val agentId: String = "",
    val items: List<TranscriptItemDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    // Session-wide and unpaginated, shipped with every page. `interactions` includes
    // ended ones. `seq`, the watermark for `transcript_since`, is null on a cold session.
    val interactions: List<InteractionEntityDto> = emptyList(),
    @SerialName("pending_interactions") val pendingInteractions: List<String> = emptyList(),
    val prompts: List<PromptEntityDto> = emptyList(),
    val agents: List<TranscriptAgentDto> = emptyList(),
    val seq: Long? = null,
)

@Serializable
data class TranscriptAgentDto(
    val agentId: String = "",
    val type: String = "",
    val parentAgentId: String? = null,
)

@Serializable
data class TranscriptApprovalRequestDto(
    val toolName: String = "",
    val action: String = "",
    val display: ToolInputDisplayDto? = null,
    val agentId: String? = null,
)

// GET /api/v1/sessions/{id}/prompts

@Serializable
data class PromptQueueData(
    val active: QueuePromptDto? = null,
    val queued: List<QueuePromptDto> = emptyList(),
)

@Serializable
data class QueuePromptDto(
    @SerialName("prompt_id") val promptId: String = "",
    @SerialName("user_message_id") val userMessageId: String? = null,
    val status: String = "",
    val content: List<ContentPartDto> = emptyList(),
    @SerialName("created_at") val createdAt: String? = null,
)

// GET /api/v1/sessions/{id}/transcript/ops

/** Only the journal coverage is read: `transcript_since` replays the batches over the
 * WebSocket. */
@Serializable
data class TranscriptCatchUpData(
    @SerialName("agent_id") val agentId: String = "",
    @SerialName("latest_seq") val latestSeq: Long = 0,
    val complete: Boolean = false,
)

/** [kind] is `turn` or `marker`, each filling only its own fields. Markers are never
 * rendered. */
@Serializable
data class TranscriptItemDto(
    val kind: String = "",
    val turnId: String = "",
    val ordinal: Int = 0,
    val state: String = "",
    val origin: TranscriptOriginDto? = null,
    // Only on user-origin turns.
    val prompt: String? = null,
    val steps: List<TranscriptStepDto> = emptyList(),
    val markerId: String? = null,
    val marker: String? = null,
)

@Serializable
data class TranscriptOriginDto(
    val kind: String = "",
    // Only on kind "task", whose `status` and `notificationId` stay inside `payload`.
    val taskId: String? = null,
    val payload: JsonObject? = null,
)

@Serializable
data class TranscriptStepDto(
    val kind: String = "",
    val stepId: String = "",
    val turnId: String = "",
    val ordinal: Int = 0,
    val state: String = "",
    val frames: List<TranscriptFrameDto> = emptyList(),
)

@Serializable
data class TranscriptFrameDto(
    val kind: String = "",
    val frameId: String = "",
    val text: String? = null,
    // "assistant" observed; "user" would be a nudge.
    val role: String? = null,
    val toolCallId: String? = null,
    val name: String? = null,
    val state: String? = null,
    val input: JsonObject? = null,
    // Warm sessions only.
    val inputText: String? = null,
    val display: JsonObject? = null,
    val progress: JsonObject? = null,
    // A string for shell-style tools, a JSON value for structured ones.
    val output: JsonElement? = null,
)
