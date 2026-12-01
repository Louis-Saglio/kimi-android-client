package fr.louissaglio.kimi.android.ui.chat

import android.net.Uri
import android.util.Base64
import fr.louissaglio.kimi.android.data.attachments.AttachmentStore
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.FileMeta
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Deliberately not a data class: identity equality keeps megabyte content compares
 * out of every UiState emission. Staged bytes never mutate. */
class AttachmentBytes(val value: ByteArray)

/** [bytes] are read at pick time, for the chip's thumbnail and the upload. */
data class PendingAttachment(
    val localId: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val bytes: AttachmentBytes,
    val status: Status = Status.Ready,
) {
    enum class Status { Ready, Uploading, Failed }

    val isImage: Boolean get() = mimeType.startsWith("image/")
}

/** Holds no state of its own: it updates ChatViewModel's UiState. */
internal class ChatAttachments(
    private val scope: () -> CoroutineScope,
    private val attachmentStore: AttachmentStore,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    private val updateState: ((ChatViewModel.UiState) -> ChatViewModel.UiState) -> Unit,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
    private val decodeDispatcher: CoroutineDispatcher,
    private val imageBytesCache: ImageBytesCache,
) {

    fun onPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope().launch {
            for (uri in uris) {
                onRead(withContext(Dispatchers.IO) { attachmentStore.read(uri) })
            }
        }
    }

    private suspend fun onRead(result: AttachmentStore.ReadResult) {
        when (result) {
            is AttachmentStore.ReadResult.Ok -> {
                val picked = result.picked
                val attachment = PendingAttachment(
                    localId = UUID.randomUUID().toString(),
                    name = picked.name,
                    sizeBytes = picked.sizeBytes,
                    mimeType = picked.mimeType,
                    bytes = AttachmentBytes(picked.bytes),
                )
                updateState { it.copy(attachments = it.attachments + attachment) }
            }
            is AttachmentStore.ReadResult.TooLarge ->
                sendEffect(
                    ChatViewModel.Effect.AttachmentPickFailed(
                        "${result.name} is too large to attach " +
                            "(limit ${AttachmentStore.MAX_PICK_BYTES / (1024 * 1024)} MiB)",
                    ),
                )
            is AttachmentStore.ReadResult.Unreadable ->
                sendEffect(ChatViewModel.Effect.AttachmentPickFailed("Could not read ${result.name}"))
        }
    }

    fun onRemoved(localId: String) {
        updateState { state ->
            state.copy(attachments = state.attachments.filterNot { it.localId == localId })
        }
    }

    suspend fun imageBytes(image: ChatMessage.Part.Image): ByteArray? =
        resolveImageBytes(chatRepository, settingsRepository, sessionId, image, decodeDispatcher, imageBytesCache)

    fun onOpen(attachment: ChatMessage.Part.Attachment) {
        val fileId = attachment.fileId ?: return
        scope().launch {
            val download = chatRepository.downloadFile(settingsRepository.current(), fileId).getOrNull()
            if (download == null) {
                sendEffect(ChatViewModel.Effect.OpenAttachmentFailed("Could not download ${attachment.name}"))
                return@launch
            }
            val uri = withContext(Dispatchers.IO) { attachmentStore.writeToCache(attachment.name, download.bytes) }
            if (uri == null) {
                sendEffect(ChatViewModel.Effect.OpenAttachmentFailed("No app can open ${attachment.name}"))
            } else {
                sendEffect(ChatViewModel.Effect.OpenFile(uri, download.mediaType, attachment.name))
            }
        }
    }

    /** The screen found no app for an [ChatViewModel.Effect.OpenFile]. */
    fun onOpenFailed(name: String) {
        scope().launch { sendEffect(ChatViewModel.Effect.OpenAttachmentFailed("No app can open $name")) }
    }

    /** Null when an upload failed: the send aborts and no prompt is posted. */
    suspend fun uploadAll(settings: ServerSettings, staged: List<PendingAttachment>): List<FileMeta>? {
        val uploaded = mutableListOf<FileMeta>()
        for (attachment in staged) {
            mark(attachment.localId, PendingAttachment.Status.Uploading)
            val result = chatRepository.uploadFile(settings, attachment.name, attachment.mimeType, attachment.bytes.value)
            result
                .onSuccess { meta ->
                    uploaded += meta
                    mark(attachment.localId, PendingAttachment.Status.Ready)
                }
                .onFailure { error ->
                    mark(attachment.localId, PendingAttachment.Status.Failed)
                    updateState { it.copy(isSending = false) }
                    sendEffect(ChatViewModel.Effect.SendFailed(error.toUserMessage()))
                    return null
                }
        }
        return uploaded
    }

    private fun mark(localId: String, status: PendingAttachment.Status) {
        updateState { state ->
            state.copy(
                attachments = state.attachments.map {
                    if (it.localId == localId) it.copy(status = status) else it
                },
            )
        }
    }
}

/** Shared by the chat and the sub-agent page. Null when nothing resolves. */
internal suspend fun resolveImageBytes(
    chatRepository: ChatRepository,
    settingsRepository: SettingsRepository,
    sessionId: String,
    image: ChatMessage.Part.Image,
    // An inline image can be megabytes of base64: decoded off the caller's Main.
    decodeDispatcher: CoroutineDispatcher,
    cache: ImageBytesCache,
): ByteArray? =
    image.base64Data?.let { data -> withContext(decodeDispatcher) { decodeBase64OrNull(data) } }
        ?: image.fileId?.let { fileId ->
            val settings = settingsRepository.current()
            val key = ImageBytesCache.Key(
                serverUrl = settings.serverUrl,
                sessionId = sessionId.takeIf { image.isSessionMedia },
                fileId = fileId,
            )
            cache.get(key) ?: run {
                val download = if (image.isSessionMedia) {
                    chatRepository.downloadSessionMedia(settings, sessionId, fileId)
                } else {
                    chatRepository.downloadFile(settings, fileId)
                }
                download.getOrNull()?.bytes?.also { cache.put(key, it) }
            }
        }

private fun decodeBase64OrNull(data: String): ByteArray? = try {
    Base64.decode(data, Base64.DEFAULT)
} catch (e: IllegalArgumentException) {
    null
}
