package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.network.ApiClient
import fr.louissaglio.kimi.android.data.network.Envelope
import fr.louissaglio.kimi.android.data.network.toAckResult
import fr.louissaglio.kimi.android.data.network.toNullableResult
import fr.louissaglio.kimi.android.data.network.toResult
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull

/** Failures come back as [Result.failure] of [DataError]. */
@Singleton
class ChatApi @Inject constructor(
    private val api: ApiClient,
    private val mapper: ChatMessageMapper,
    private val conversations: ConversationMapper,
) {
    /** One page of [agentId]'s turns, oldest first: the turns below [beforeOrdinal].
     * The page can hold fewer than [pageSize] turns (the server caps it at 1 MiB). An
     * unknown session or agent fails with [DataError.Api] 40401. */
    suspend fun turns(
        settings: ServerSettings,
        sessionId: String,
        agentId: String,
        beforeOrdinal: Int,
        pageSize: Int,
    ): Result<Conversation> =
        api.get(settings, "/api/v1/sessions/$sessionId/agents/$agentId/turns?before_ordinal=$beforeOrdinal&page_size=$pageSize") { body ->
            api.json.decodeFromString<Envelope<TurnsPageDto>>(body).toResult().map { page ->
                Conversation(page.turns.map(conversations::toDomain), page.hasMore)
            }
        }

    suspend fun downloadFile(settings: ServerSettings, fileId: String): Result<FileDownload> =
        api.getResponse(settings, "/api/v1/files/$fileId") { response ->
            Result.success(
                FileDownload(
                    bytes = response.body?.bytes() ?: ByteArray(0),
                    mediaType = response.body?.contentType()?.toString()
                        ?: "application/octet-stream",
                ),
            )
        }

    /** The route of a `session_media` image source. Its errors are plain HTTP 404s, not
     * envelopes. */
    suspend fun downloadSessionMedia(settings: ServerSettings, sessionId: String, fileId: String): Result<FileDownload> =
        api.getResponse(settings, "/api/v1/sessions/$sessionId/media/$fileId") { response ->
            Result.success(
                FileDownload(
                    bytes = response.body?.bytes() ?: ByteArray(0),
                    mediaType = response.body?.contentType()?.toString()
                        ?: "application/octet-stream",
                ),
            )
        }

    /** The server sniffs the returned [FileMeta.mediaType] from the bytes, so it, not the
     * declared [mediaType], decides the prompt part kind in [postPrompt]. */
    suspend fun uploadFile(
        settings: ServerSettings,
        name: String,
        mediaType: String,
        bytes: ByteArray,
    ): Result<FileMeta> {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                name,
                bytes.toRequestBody(mediaType.toMediaTypeOrNull()),
            )
            .addFormDataPart("name", name)
            .build()
        return api.post(settings, "/api/v1/files", body) { responseBody ->
            api.json.decodeFromString<Envelope<FileUploadData>>(responseBody).toResult().map { data ->
                FileMeta(id = data.id, name = data.name, mediaType = data.mediaType, sizeBytes = data.size)
            }
        }
    }

    suspend fun postPrompt(settings: ServerSettings, sessionId: String, request: PromptRequest): Result<SentPrompt> =
        submitPrompt(settings, "/api/v1/sessions/$sessionId/prompts", request)

    /** Steers [request] into the running turn, or starts a turn like [postPrompt] when the
     * session is idle. On a busy session the server answers once the steer lands: at once
     * mid-reply, which it interrupts, but only when a running tool ends. */
    suspend fun postDirectSteer(settings: ServerSettings, sessionId: String, request: PromptRequest): Result<SentPrompt> =
        submitPrompt(settings, "/api/v1/sessions/$sessionId/steer", request, STEER_READ_TIMEOUT)

    private suspend fun submitPrompt(
        settings: ServerSettings,
        path: String,
        request: PromptRequest,
        readTimeout: Duration? = null,
    ): Result<SentPrompt> {
        val body = api.jsonBody {
            put("prompt_id", request.promptId)
            putJsonArray("content") {
                for (attachment in request.attachments) {
                    if (attachment.isImage) {
                        addJsonObject {
                            put("type", "image")
                            putJsonObject("source") {
                                put("kind", "file")
                                put("file_id", attachment.id)
                            }
                        }
                    } else {
                        addJsonObject {
                            put("type", "file")
                            put("file_id", attachment.id)
                            put("name", attachment.name)
                            put("media_type", attachment.mediaType)
                            put("size", attachment.sizeBytes)
                        }
                    }
                }
                if (request.text.isNotBlank()) {
                    addJsonObject {
                        put("type", "text")
                        put("text", request.text)
                    }
                }
            }
            if (request.model != null) put("model", request.model)
            if (request.thinking != null) put("thinking", request.thinking)
            if (request.permissionMode != null) put("permission_mode", request.permissionMode)
            put("swarm_mode", request.swarmMode)
        }
        return api.post(settings, path, body, readTimeout) { responseBody ->
            api.json.decodeFromString<Envelope<PromptData>>(responseBody).toResult().map { data ->
                SentPrompt(
                    promptId = data.promptId,
                    status = when (data.status) {
                        "running" -> SentPrompt.Status.Running
                        "queued" -> SentPrompt.Status.Queued
                        else -> SentPrompt.Status.Refused
                    },
                )
            }
        }
    }

    /** Withdraws a queued prompt; no frame follows. On the running prompt the same route
     * stops its turn. A prompt no longer queued or running fails with [DataError.Api] 40402. */
    suspend fun abortQueuedPrompt(settings: ServerSettings, sessionId: String, promptId: String): Result<Unit> =
        api.post(settings, "/api/v1/sessions/$sessionId/prompts/$promptId:abort", api.jsonBody {}) { body ->
            api.json.decodeFromString<Envelope<JsonObject>>(body).toAckResult()
        }

    /** Stops the turn of [agentId], the main agent when null. Answers the server's
     * `cancelled`: false when nothing was running. Only the turn's or the task's end in
     * the conversation proves it stopped. */
    suspend fun cancelTurn(settings: ServerSettings, sessionId: String, agentId: String? = null): Result<Boolean> {
        val body = api.jsonBody {
            if (agentId != null) put("agent_id", agentId)
        }
        return api.post(settings, "/api/v1/sessions/$sessionId:cancel", body) { responseBody ->
            api.json.decodeFromString<Envelope<CancelData>>(responseBody).toResult().map { it.cancelled }
        }
    }

    /** Resumes the main agent's latest turn when it ended interrupted or failed. The
     * resumed work arrives as a new turn on the conversation, opened without a
     * `user_message`. 40940: no such turn; 40901: the session is busy. */
    suspend fun continueSession(settings: ServerSettings, sessionId: String): Result<Unit> =
        api.post(settings, "/api/v1/sessions/$sessionId:continue", api.jsonBody {}) { body ->
            api.json.decodeFromString<Envelope<JsonObject>>(body).toAckResult()
        }

    /** Success only confirms the decision: the card clears on the `ended` `interaction`
     * frame every subscriber receives. */
    suspend fun postApprovalDecision(
        settings: ServerSettings,
        sessionId: String,
        approvalId: String,
        decision: ApprovalDecision,
    ): Result<Unit> {
        val body = api.jsonBody {
            put("kind", "approval")
            when (decision) {
                ApprovalDecision.Approve -> put("decision", "approved")
                ApprovalDecision.ApproveForSession -> {
                    put("decision", "approved")
                    put("scope", "session")
                }
                is ApprovalDecision.Reject -> {
                    put("decision", "rejected")
                    decision.feedback?.let { put("feedback", it) }
                }
            }
        }
        return postInteraction(settings, sessionId, approvalId, body)
    }

    private suspend fun postInteraction(
        settings: ServerSettings,
        sessionId: String,
        interactionId: String,
        body: RequestBody,
    ): Result<Unit> =
        api.post(settings, "/api/v1/sessions/$sessionId/interactions/$interactionId", body) { responseBody ->
            api.json.decodeFromString<Envelope<JsonObject>>(responseBody).toAckResult()
        }

    /** `docs/server-api.md → Interactions`. */
    suspend fun answerQuestion(
        settings: ServerSettings,
        sessionId: String,
        questionId: String,
        answers: List<QuestionAnswer>,
    ): Result<Unit> {
        val body = api.jsonBody {
            put("kind", "question")
            putJsonObject("answers") {
                for (answer in answers) {
                    putJsonObject(answer.itemId) {
                        when (answer) {
                            is QuestionAnswer.OptionPick -> {
                                put("kind", "single")
                                put("option_id", answer.optionId)
                            }
                            is QuestionAnswer.Other -> {
                                put("kind", "other")
                                put("text", answer.text)
                            }
                            is QuestionAnswer.Multi -> {
                                put("kind", "multi")
                                putJsonArray("option_ids") { answer.optionIds.forEach { add(it) } }
                            }
                            is QuestionAnswer.MultiWithOther -> {
                                put("kind", "multi_with_other")
                                putJsonArray("option_ids") { answer.optionIds.forEach { add(it) } }
                                put("other_text", answer.otherText)
                            }
                        }
                    }
                }
            }
        }
        return postInteraction(settings, sessionId, questionId, body)
    }

    suspend fun dismissQuestion(
        settings: ServerSettings,
        sessionId: String,
        questionId: String,
    ): Result<Unit> =
        postInteraction(
            settings, sessionId, questionId,
            api.jsonBody {
                put("kind", "question")
                put("dismissed", true)
            },
        )

    /** What fills the main agent's context window. Groups of a role the app does not
     * know are left out. */
    suspend fun contextSummary(settings: ServerSettings, sessionId: String): Result<ContextSummary> =
        api.get(settings, "/api/v1/sessions/$sessionId/context/summary") { body ->
            api.json.decodeFromString<Envelope<ContextSummaryDto>>(body).toResult().map { summary ->
                ContextSummary(
                    usedTokens = summary.tokens.used,
                    groups = summary.groups
                        .mapNotNull { group ->
                            ContextRole.fromWire(group.role)?.let { ContextGroup(it, group.count, group.tokens) }
                        }
                        .sortedByDescending { it.tokens },
                )
            }
        }

    /** The ack only confirms the request; the progress arrives over the WebSocket. */
    suspend fun compact(settings: ServerSettings, sessionId: String): Result<Unit> =
        api.post(settings, "/api/v1/sessions/$sessionId:compact", api.jsonBody {}) { body ->
            api.json.decodeFromString<Envelope<JsonObject>>(body).toAckResult()
        }

    private companion object {
        /** Past it the composer offers Retry, which waits on the same steer again. */
        val STEER_READ_TIMEOUT = 10.minutes
    }
}
