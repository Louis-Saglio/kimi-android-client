package fr.louissaglio.kimi.android.data.chat

/** [mediaType] is sniffed by the server; it decides whether a prompt sends the file as an
 * `image` or a `file` part. */
data class FileMeta(
    val id: String,
    val name: String,
    val mediaType: String,
    val sizeBytes: Long,
) {
    val isImage: Boolean get() = mediaType.startsWith("image/")
}

/** [mediaType] is the response Content-Type. */
data class FileDownload(
    val bytes: ByteArray,
    val mediaType: String,
) {
    override fun equals(other: Any?): Boolean =
        other is FileDownload && bytes.contentEquals(other.bytes) && mediaType == other.mediaType

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + mediaType.hashCode()
}
