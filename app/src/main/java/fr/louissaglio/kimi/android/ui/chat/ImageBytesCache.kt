package fr.louissaglio.kimi.android.ui.chat

import javax.inject.Inject
import javax.inject.Singleton

/**
 * A thumbnail's `produceState` restarts every time its row re-enters composition, so
 * without this cache every re-entry is a fresh download. A file id never names
 * different bytes, so entries need no invalidation.
 */
@Singleton
class ImageBytesCache @Inject constructor() {

    /** [sessionId] is null for a plain `/files` id; `session_media` ids are
     * session-scoped on the server. */
    data class Key(val serverUrl: String, val sessionId: String?, val fileId: String)

    private val entries = LinkedHashMap<Key, ByteArray>(16, 0.75f, true)
    private var totalBytes = 0L

    @Synchronized
    fun get(key: Key): ByteArray? = entries[key]

    @Synchronized
    fun put(key: Key, bytes: ByteArray) {
        if (bytes.size > MAX_BYTES) return
        entries.put(key, bytes)?.let { totalBytes -= it.size }
        totalBytes += bytes.size
        val eldest = entries.entries.iterator()
        while (totalBytes > MAX_BYTES && eldest.hasNext()) {
            totalBytes -= eldest.next().value.size
            eldest.remove()
        }
    }

    private companion object {
        /** Roughly a dozen phone screenshots — enough for a screenshot-heavy turn. */
        const val MAX_BYTES = 16L * 1024 * 1024
    }
}
