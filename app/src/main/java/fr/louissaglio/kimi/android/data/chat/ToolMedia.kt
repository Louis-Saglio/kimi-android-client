package fr.louissaglio.kimi.android.data.chat

/** One `media[]` entry of a tool call (docs/server-api.md → Conversation → Items).
 * [name] is absent on `ReadMediaFile`'s captured results. */
data class ToolMedia(
    val fileId: String,
    val kind: Kind,
    val name: String? = null,
) {
    enum class Kind { Image, Video }

    /** Null for a video: it is never decoded as an image. */
    fun toImagePart(): ChatMessage.Part.Image? =
        if (kind == Kind.Image) {
            ChatMessage.Part.Image(base64Data = null, fileId = fileId, isSessionMedia = true, name = name)
        } else {
            null
        }
}
