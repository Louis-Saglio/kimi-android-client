package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.network.ApiClient
import fr.louissaglio.kimi.android.data.network.Envelope
import fr.louissaglio.kimi.android.data.network.toResult
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import javax.inject.Inject
import javax.inject.Singleton

/** `GET .../prompts` (docs/server-api.md, Prompts → Queue snapshot): the only place
 * a queued prompt shows before its turn starts. Queue changes are not pushed. */
@Singleton
class PromptQueueApi @Inject constructor(
    private val api: ApiClient,
    private val mapper: ChatMessageMapper,
) {
    /** The running prompt and the queued ones, in queue order. Each prompt's content
     * maps through the message mapper, so a queued bubble renders like the echo of a
     * prompt this client sent. */
    suspend fun promptQueue(settings: ServerSettings, sessionId: String): Result<PromptQueue> =
        api.get(settings, "/api/v1/sessions/$sessionId/prompts") { body ->
            api.json.decodeFromString<Envelope<PromptQueueData>>(body).toResult().map { data ->
                PromptQueue(
                    active = data.active?.let(::toDomain),
                    queued = data.queued.map(::toDomain),
                )
            }
        }

    private fun toDomain(dto: QueuePromptDto): QueuedPrompt {
        val messageId = dto.userMessageId?.takeIf { it.isNotBlank() } ?: dto.promptId
        return QueuedPrompt(
            promptId = dto.promptId,
            message = mapper.toDomain(
                MessageDto(id = messageId, role = "user", content = dto.content, createdAt = dto.createdAt),
            ),
        )
    }
}

/** The main agent's prompt queue (`GET .../prompts`): [active] is the running prompt,
 * [queued] the waiting ones in queue order. */
data class PromptQueue(
    val active: QueuedPrompt?,
    val queued: List<QueuedPrompt>,
) {
    companion object {
        val Empty = PromptQueue(active = null, queued = emptyList())
    }
}

/** One prompt of the queue: [message] is the submitted content as a user message whose
 * id is the prompt's user message id. */
data class QueuedPrompt(
    val promptId: String,
    val message: ChatMessage,
)

/** A prompt the server accepted. [promptId] is also the id of the user message that
 * will carry it. [Status.Refused] covers `blocked` (a hook rejected it) and `failed`:
 * no turn runs it. */
data class SentPrompt(
    val promptId: String,
    val status: Status,
) {
    enum class Status { Running, Queued, Refused }
}
