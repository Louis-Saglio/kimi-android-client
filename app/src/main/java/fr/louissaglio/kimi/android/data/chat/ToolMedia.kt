package fr.louissaglio.kimi.android.data.chat

/** A session-media part of a tool result: docs/server-api.md → Messages → History.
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

/** A plain-string output is all [text]. */
data class ToolOutput(
    val text: String,
    val media: List<ToolMedia> = emptyList(),
)
