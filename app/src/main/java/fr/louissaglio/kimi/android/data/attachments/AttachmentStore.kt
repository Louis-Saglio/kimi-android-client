package fr.louissaglio.kimi.android.data.attachments

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AttachmentStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    /** Blocking: call off the main thread. */
    fun read(uri: Uri): ReadResult {
        val resolver = context.contentResolver
        var name: String? = null
        var size: Long = -1
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                    ?.let { name = cursor.getString(it) }
                cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }
                    ?.let { size = cursor.getLong(it) }
            }
        }
        val displayName = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: "attachment"
        return readPicked(displayName, size, resolver.getType(uri)) {
            resolver.openInputStream(uri)
        }
    }

    /** Blocking. */
    fun writeToCache(name: String, bytes: ByteArray): Uri? = runCatching {
        val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
        val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "attachment" }
        val file = File(dir, safeName).apply { writeBytes(bytes) }
        // The authority and the cache path must match the manifest provider and
        // res/xml/file_paths.xml.
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()

    /** The server re-sniffs [mimeType] from the bytes anyway. */
    class Picked(
        val name: String,
        val sizeBytes: Long,
        val mimeType: String,
        val bytes: ByteArray,
    )

    sealed interface ReadResult {
        data class Ok(val picked: Picked) : ReadResult

        data class TooLarge(val name: String) : ReadResult

        data class Unreadable(val name: String) : ReadResult
    }

    companion object {
        /** The app's own cap; the server has none. It keeps a multi-GB video out of the
         * cache and of UiState memory. */
        const val MAX_PICK_BYTES = 256L * 1024 * 1024
    }
}

/** [advertisedSize] is -1 when the provider omits it. Providers lie, so the capped
 * stream read is the real guard. */
private fun readPicked(
    displayName: String,
    advertisedSize: Long,
    mimeType: String?,
    openStream: () -> InputStream?,
): AttachmentStore.ReadResult {
    val max = AttachmentStore.MAX_PICK_BYTES
    if (advertisedSize > max) return AttachmentStore.ReadResult.TooLarge(displayName)
    val stream = runCatching { openStream() }.getOrNull()
        ?: return AttachmentStore.ReadResult.Unreadable(displayName)
    return when (val result = stream.use { it.readCapped(max) }) {
        is CappedRead.Ok -> AttachmentStore.ReadResult.Ok(
            AttachmentStore.Picked(
                name = displayName,
                sizeBytes = if (advertisedSize >= 0) advertisedSize else result.bytes.size.toLong(),
                mimeType = mimeType ?: "application/octet-stream",
                bytes = result.bytes,
            ),
        )
        CappedRead.Overflow -> AttachmentStore.ReadResult.TooLarge(displayName)
        CappedRead.Failed -> AttachmentStore.ReadResult.Unreadable(displayName)
    }
}

private sealed interface CappedRead {
    class Ok(val bytes: ByteArray) : CappedRead
    data object Overflow : CappedRead
    data object Failed : CappedRead
}

private fun InputStream.readCapped(max: Long): CappedRead {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    try {
        while (true) {
            val read = read(buffer, 0, minOf(buffer.size.toLong(), max + 1 - total).toInt())
            if (read < 0) return CappedRead.Ok(out.toByteArray())
            total += read
            if (total > max) return CappedRead.Overflow
            out.write(buffer, 0, read)
        }
    } catch (_: IOException) {
        return CappedRead.Failed
    }
}
