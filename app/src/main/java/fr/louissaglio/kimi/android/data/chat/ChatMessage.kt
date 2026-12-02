package fr.louissaglio.kimi.android.data.chat

import java.time.Instant

/** A queued prompt's content. [createdAt] is null when the queue gives no readable
 * time. */
data class ChatMessage(
    val id: String,
    val parts: List<Part>,
    val createdAt: Instant? = null,
) {
    sealed interface Part {
        data class Text(val text: String) : Part

        /** A non-image uploaded file. A null [fileId] means the bytes cannot be fetched
         * back and the chip is inert. */
        data class Attachment(
            val name: String,
            val mimeType: String,
            val sizeBytes: Long,
            val fileId: String?,
        ) : Part

        /** [isSessionMedia]: [fileId] is fetched from the session's media route rather than
         * `/api/v1/files/{id}`. */
        data class Image(
            val base64Data: String?,
            val fileId: String?,
            val isSessionMedia: Boolean = false,
            val name: String? = null,
        ) : Part
    }
}
