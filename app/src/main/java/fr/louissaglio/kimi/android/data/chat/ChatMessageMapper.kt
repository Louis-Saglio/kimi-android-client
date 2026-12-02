package fr.louissaglio.kimi.android.data.chat

import android.util.Log
import fr.louissaglio.kimi.android.data.parseOrNull
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** Wire DTO → domain mapping for the prompt queue and the `interaction` frame, and the
 * renderings derived from payloads (summaries, pretty-printed details). */
@Singleton
class ChatMessageMapper @Inject constructor(private val json: Json) {

    private val prettyJson = Json(json) { prettyPrint = true }

    /** Renders a wire JSON value for the expanded tool row: a plain string comes out as
     * its raw text (shell output stays untouched), anything else as pretty-printed JSON. */
    fun formatDetail(element: JsonElement?): String = when {
        element == null || element is JsonNull -> ""
        element is JsonPrimitive && element.isString -> element.content
        else -> prettyJson.encodeToString(JsonElement.serializer(), element)
    }

    /** The compact argument preview for the approval card (the display command for
     * shell calls, else the action). */
    fun summary(display: ToolInputDisplayDto?, action: String): String =
        display?.command?.takeIf { it.isNotBlank() } ?: action

    /** The plan Markdown of an `ExitPlanMode` review (`plan_review` display), shown
     * above Allow/Deny. Null for any other display, which shows the [summary] only. */
    fun planReview(display: ToolInputDisplayDto?): String? =
        display?.takeIf { it.kind == PLAN_REVIEW_KIND }?.plan?.takeIf { it.isNotBlank() }

    /** A question interaction's request → the wizard's domain question. [questionId] is
     * the interaction id (the one the response route takes); [toolCallId] links the
     * card to its `AskUserQuestion` row; [agentId] is the asking agent. */
    private fun toPendingQuestion(
        request: QuestionRequestDto,
        questionId: String,
        toolCallId: String?,
        agentId: String?,
    ): PendingQuestion = PendingQuestion(
        questionId = questionId,
        toolCallId = toolCallId?.takeIf { it.isNotBlank() } ?: request.toolCallId,
        items = request.questions.map { item ->
            PendingQuestion.Item(
                id = item.id,
                header = item.header,
                text = item.question,
                options = item.options.map { PendingQuestion.Option(it.id, it.label, it.description) },
                allowOther = item.allowOther,
                multiSelect = item.multiSelect,
            )
        },
        agentId = agentId?.takeIf { it.isNotBlank() } ?: MAIN_AGENT_ID,
    )

    /** A queued prompt's submitted content as the user message [id]. Its text and image
     * parts render; a file part has no bubble content. */
    fun queuedMessage(id: String, content: List<ContentPartDto>, createdAt: String?): ChatMessage =
        ChatMessage(
            id = id,
            parts = content.mapNotNull(::userPart),
            // A malformed timestamp must not fail the whole message: drop it, keep the rest.
            createdAt = createdAt?.let { parseOrNull { Instant.parse(it) } },
        )

    /** A part left blank once its internal envelopes are stripped is dropped. */
    private fun userPart(dto: ContentPartDto): ChatMessage.Part? = when (dto.type) {
        "text" -> dto.text
            ?.let(InternalEnvelopes::strip)
            ?.takeIf { it.isNotBlank() }
            ?.let { ChatMessage.Part.Text(it) }
        "image" -> dto.source?.let { toDomain(it)?.copy(name = dto.name) }
        else -> null
    }

    private fun toDomain(dto: MediaSourceDto): ChatMessage.Part.Image? = when (dto.kind) {
        "base64" -> dto.data?.let { ChatMessage.Part.Image(base64Data = it, fileId = null) }
        "url" -> dto.url?.let { parseDataUrl(it) }
        "file" -> dto.fileId?.let { ChatMessage.Part.Image(base64Data = null, fileId = it) }
        // The id is session-scoped (docs/server-api.md, Files → Session media).
        "session_media" -> dto.fileId?.let {
            ChatMessage.Part.Image(base64Data = null, fileId = it, isSessionMedia = true)
        }
        else -> null
    }

    /** Only a `data:<mime>;base64,…` url is shown: the image is never fetched. */
    private fun parseDataUrl(url: String): ChatMessage.Part.Image? =
        DATA_URL_RE.matchEntire(url)?.let {
            ChatMessage.Part.Image(base64Data = it.groupValues[2], fileId = null)
        }

    /**
     * The flat `interaction` frame → the change it makes to the session's pending
     * interactions: `pending` adds or replaces one (an approval's card id is the
     * interaction id, the one the response route takes; its summary is the display
     * command, else the action), `ended` removes it whatever the outcome. Null for
     * another kind, an unknown status or an undecodable request.
     */
    fun toInteraction(frame: InteractionFrame): InteractionChange? {
        if (frame.interactionId.isBlank() || frame.kind !in INTERACTION_KINDS) return null
        return when (frame.status) {
            "pending" -> when (frame.kind) {
                "approval" -> frame.request?.let {
                    parseOrNull(onFailure = { e -> Log.w(TAG, "Dropping undecodable approval '${frame.interactionId}'", e) }) {
                        json.decodeFromJsonElement<ApprovalInteractionRequestDto>(it)
                    }
                }?.let { request ->
                    InteractionChange.ApprovalPending(
                        PendingApprovalRequest(
                            approvalId = frame.interactionId,
                            toolName = request.toolName,
                            summary = summary(request.toolInputDisplay, request.action),
                            agentId = frame.agentId.takeIf { it.isNotBlank() } ?: MAIN_AGENT_ID,
                            plan = planReview(request.toolInputDisplay),
                            isPlanReview = request.toolName == EXIT_PLAN_MODE_TOOL_NAME ||
                                request.toolInputDisplay?.kind == PLAN_REVIEW_KIND,
                        ),
                    )
                }
                else -> frame.request?.let {
                    parseOrNull(onFailure = { e -> Log.w(TAG, "Dropping undecodable question '${frame.interactionId}'", e) }) {
                        json.decodeFromJsonElement<QuestionRequestDto>(it)
                    }
                }?.let { request ->
                    InteractionChange.QuestionPending(
                        toPendingQuestion(request, frame.interactionId, frame.toolCallId, frame.agentId),
                    )
                }
            }
            "ended" -> InteractionChange.Ended(frame.interactionId)
            else -> null
        }
    }

    private companion object {
        const val TAG = "ChatMessageMapper"
        const val PLAN_REVIEW_KIND = "plan_review"
        const val EXIT_PLAN_MODE_TOOL_NAME = "ExitPlanMode"
        val INTERACTION_KINDS = setOf("approval", "question")
        val DATA_URL_RE = Regex("""^data:([^;,]+);base64,(.*)$""", RegexOption.DOT_MATCHES_ALL)
    }
}

/** What one `interaction` frame does to the session's pending interactions. */
sealed interface InteractionChange {
    val interactionId: String

    data class ApprovalPending(val approval: PendingApprovalRequest) : InteractionChange {
        override val interactionId: String get() = approval.approvalId
    }

    data class QuestionPending(val question: PendingQuestion) : InteractionChange {
        override val interactionId: String get() = question.questionId
    }

    data class Ended(override val interactionId: String) : InteractionChange
}
