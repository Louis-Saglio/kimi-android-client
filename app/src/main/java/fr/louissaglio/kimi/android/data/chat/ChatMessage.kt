package fr.louissaglio.kimi.android.data.chat

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** [createdAt] is null on splice echoes, which carry no timestamp. */
data class ChatMessage(
    val id: String,
    val role: Role,
    val parts: List<Part>,
    val createdAt: Instant? = null,
    /** The message's `origin.kind`; null for regular user/assistant messages. */
    val originKind: String? = null,
) {
    enum class Role { User, Assistant, Tool, Other }

    sealed interface Part {
        data class Text(val text: String) : Part
        data class Thinking(val text: String) : Part

        /** [input] is the pretty-printed input, the expanded row's fallback when the call
         * carried no object [args]. */
        data class ToolUse(
            val toolCallId: String,
            val toolName: String,
            val preview: String = "",
            val input: String = "",
            val args: JsonObject? = null,
        ) : Part

        /** [media] is empty for a plain-string output. */
        data class ToolResult(
            val toolCallId: String,
            val isError: Boolean,
            val output: String = "",
            val media: List<ToolMedia> = emptyList(),
        ) : Part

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

data class MessagePage(
    val items: List<ChatMessage>,
    val hasMore: Boolean,
)

/** Marks the persisted compaction summary, and the id-less summary of a compaction's
 * `undo` rewrite: both render as a divider, never a user bubble. */
const val ORIGIN_KIND_COMPACTION_SUMMARY = "compaction_summary"
