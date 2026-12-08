package fr.louissaglio.kimi.android.data.chat

import android.util.Log
import fr.louissaglio.kimi.android.data.parseOrNull
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

/** Conversation DTOs → the domain [Conversation] types. */
@Singleton
class ConversationMapper @Inject constructor(
    private val json: Json,
    private val messages: ChatMessageMapper,
) {

    fun toDomain(dto: TurnDto): Turn = Turn(
        turnId = dto.turnId,
        ordinal = dto.ordinal,
        running = dto.status == "running",
        outcome = outcome(dto.outcome),
        endReason = dto.endReason,
        error = dto.error?.message?.let { TurnError(it, dto.error.code) },
        retry = dto.retry?.let(::toDomain),
        turnNumber = dto.turnNumber,
        startedAt = instant(dto.startedAt),
        steps = dto.steps.map { TurnStep(it.index, it.outcome) },
        items = dto.items.mapNotNull { (it as? JsonObject)?.let(::item) },
        continuation = dto.continuation,
    )

    /** Null when the retry names no attempt budget. */
    fun toDomain(dto: TurnRetryDto): TurnRetry? =
        dto.takeIf { it.maxAttempts > 0 }?.let {
            TurnRetry(it.attempt, it.nextAttempt, it.maxAttempts, it.error?.message.orEmpty())
        }

    fun toDomain(dto: TurnStepDto): TurnStep = TurnStep(dto.index, dto.outcome)

    /** Null for an item without an id or one that does not decode. */
    fun item(raw: JsonObject): Item? {
        val dto = parseOrNull(onFailure = { e -> Log.w(TAG, "Dropping undecodable item", e) }) {
            json.decodeFromJsonElement<ItemDto>(raw)
        } ?: return null
        val id = dto.itemId?.takeIf { it.isNotBlank() } ?: return null
        val running = dto.status == "running"
        val outcome = if (running) null else outcome(dto.outcome) ?: Turn.Outcome.Completed
        return when (dto.type) {
            "user_message" -> Item.UserMessage(
                itemId = id,
                running = running,
                outcome = outcome,
                promptIds = dto.promptIds.orEmpty(),
                originKind = dto.origin?.kind,
                text = InternalEnvelopes.strip(dto.text.orEmpty()),
                attachments = attachments(dto.attachments).orEmpty(),
                images = images(dto.attachments).orEmpty(),
                skills = skills(dto.skills).orEmpty(),
                createdAt = instant(dto.createdAt),
            )
            "assistant_message" -> Item.AssistantMessage(id, running, outcome, dto.text.orEmpty())
            "reasoning" -> Item.Reasoning(id, running, outcome, dto.text.orEmpty())
            "tool_call" -> Item.ToolCall(
                itemId = id,
                running = running,
                outcome = outcome,
                name = dto.name.orEmpty(),
                stage = dto.stage,
                input = dto.input as? JsonObject,
                inputText = dto.inputText.orEmpty(),
                output = output(dto.output).orEmpty(),
                error = errorText(dto.error),
                display = display(dto.display),
                media = media(dto.media).orEmpty(),
                taskId = dto.taskId,
                interactionId = dto.interactionId,
                startedAt = instant(dto.startedAt),
                agentRefs = agentRefs(dto.agentRefs).orEmpty(),
            )
            "system" if dto.kind == "compaction" -> Item.Compaction(
                itemId = id,
                running = running,
                outcome = outcome,
                summary = dto.summary.orEmpty(),
                tokensBefore = dto.tokensBefore,
                tokensAfter = dto.tokensAfter,
                compactedCount = dto.compactedCount,
                manual = dto.trigger == "manual",
                error = errorText(dto.error),
            )
            else -> Item.Other(id, running, outcome, dto.type.orEmpty())
        }
    }

    fun toPatch(dto: ItemDto): ItemPatch = ItemPatch(
        running = dto.status?.let { it == "running" },
        outcome = outcome(dto.outcome),
        text = dto.text,
        promptIds = dto.promptIds,
        attachments = attachments(dto.attachments),
        images = images(dto.attachments),
        skills = skills(dto.skills),
        stage = dto.stage,
        input = dto.input as? JsonObject,
        inputText = dto.inputText,
        output = output(dto.output),
        error = errorText(dto.error),
        display = display(dto.display),
        media = media(dto.media),
        taskId = dto.taskId,
        interactionId = dto.interactionId,
        startedAt = instant(dto.startedAt),
        agentRefs = agentRefs(dto.agentRefs),
    )

    fun deltaField(field: String?): ConversationFrame.ItemDelta.Field? = when (field) {
        "text" -> ConversationFrame.ItemDelta.Field.Text
        "input_text" -> ConversationFrame.ItemDelta.Field.InputText
        "output" -> ConversationFrame.ItemDelta.Field.Output
        else -> null
    }

    fun toDomain(dto: NoticeFrame): SessionNotice = SessionNotice(
        agentId = dto.agentId,
        level = when (dto.level) {
            "error" -> SessionNotice.Level.Error
            "warning" -> SessionNotice.Level.Warning
            else -> SessionNotice.Level.Info
        },
        title = dto.title,
        detail = dto.detail?.takeIf { it.isNotBlank() },
        code = dto.code,
    )

    private fun attachments(dtos: List<UserAttachmentDto>?): List<ChatMessage.Part.Attachment>? =
        dtos?.filter { it.kind != "image" }?.map {
            ChatMessage.Part.Attachment(it.name.orEmpty(), it.mediaType.orEmpty(), it.size, it.fileId)
        }

    private fun images(dtos: List<UserAttachmentDto>?): List<ChatMessage.Part.Image>? =
        dtos?.filter { it.kind == "image" && it.fileId != null }?.map {
            ChatMessage.Part.Image(base64Data = null, fileId = it.fileId, isSessionMedia = true, name = it.name)
        }

    private fun skills(dtos: List<UserSkillDto>?): List<SkillActivation>? =
        dtos?.filter { it.name.isNotBlank() }?.map { SkillActivation(it.name, it.args?.takeIf { args -> args.isNotBlank() }) }

    private fun agentRefs(dtos: List<AgentRefDto>?): List<AgentRef>? =
        dtos?.filter { it.agentId.isNotBlank() }?.map { dto ->
            AgentRef(
                agentId = dto.agentId,
                role = when (dto.role) {
                    "child" -> AgentRef.Role.Child
                    "member" -> AgentRef.Role.Member
                    else -> AgentRef.Role.Other
                },
                swarmIndex = dto.swarmIndex,
                taskId = dto.taskId?.takeIf { it.isNotBlank() },
            )
        }

    private fun outcome(wire: String?): Turn.Outcome? = when (wire) {
        null -> null
        "completed" -> Turn.Outcome.Completed
        "interrupted" -> Turn.Outcome.Interrupted
        "failed" -> Turn.Outcome.Failed
        else -> Turn.Outcome.Other
    }

    private fun output(element: JsonElement?): String? = element?.let { messages.formatDetail(it) }

    private fun errorText(element: JsonElement?): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull
        is JsonObject -> (element["message"] as? JsonPrimitive)?.contentOrNull
        else -> null
    }

    private fun display(raw: JsonObject?): ToolDisplay? {
        val dto = raw?.let {
            parseOrNull(onFailure = { e -> Log.w(TAG, "Ignoring undecodable tool display", e) }) {
                json.decodeFromJsonElement<ToolInputDisplayDto>(it)
            }
        } ?: return null
        return ToolDisplay(
            kind = dto.kind,
            command = dto.command,
            agentName = dto.agentName,
            prompt = dto.prompt,
            background = dto.background,
            plan = dto.plan,
            path = dto.path,
        )
    }

    private fun media(dtos: List<ItemMediaDto>?): List<ToolMedia>? = dtos?.mapNotNull { dto ->
        val fileId = dto.fileId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        when (dto.kind) {
            "image" -> ToolMedia(fileId, ToolMedia.Kind.Image)
            "video" -> ToolMedia(fileId, ToolMedia.Kind.Video)
            else -> null
        }
    }

    private fun instant(wire: String?): Instant? = wire?.let { parseOrNull { Instant.parse(it) } }

    private companion object {
        const val TAG = "ConversationMapper"
    }
}
