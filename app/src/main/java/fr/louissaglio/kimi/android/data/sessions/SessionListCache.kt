package fr.louissaglio.kimi.android.data.sessions

import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One file per server base URL, so switching servers never shows another server's
 * sessions. No schema versioning: an undecodable file is deleted and the next refresh
 * rewrites it.
 */
class SessionListCache(
    private val dir: File,
    private val json: Json,
) {

    /** Blocking. */
    fun load(serverKey: String): Entry? {
        val file = fileFor(serverKey)
        if (!file.isFile) return null
        val entry = runCatching { json.decodeFromString<CachedList>(file.readText()).toEntry() }.getOrNull()
        if (entry == null) {
            Log.w(TAG, "Deleting undecodable session list cache ${file.name}")
            file.delete()
        }
        return entry
    }

    /** Blocking. Never throws: a cache failure must not break the collection it serves. */
    fun save(serverKey: String, sessions: List<Session>, hasMore: Boolean) {
        runCatching {
            dir.mkdirs()
            fileFor(serverKey).writeText(json.encodeToString(sessions.toCachedList(hasMore)))
        }.onFailure { Log.w(TAG, "Session list cache save failed", it) }
    }

    private fun fileFor(serverKey: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(serverKey.toByteArray(Charsets.UTF_8))
        return File(dir, hash.joinToString("") { "%02x".format(it) } + ".json")
    }

    data class Entry(
        val sessions: List<Session>,
        val hasMore: Boolean,
    )

    private companion object {
        const val TAG = "SessionListCache"
    }
}

// Defaults keep older files decodable when a field is added.

@Serializable
private data class CachedList(
    val sessions: List<CachedSession> = emptyList(),
    val hasMore: Boolean = false,
)

@Serializable
private data class CachedSession(
    val id: String,
    val workspaceId: String? = null,
    val title: String? = null,
    val cwd: String? = null,
    /** Epoch milliseconds. */
    val updatedAt: Long = 0,
    val isRunning: Boolean = false,
    val isAwaitingInteraction: Boolean = false,
    val isLastTurnInterrupted: Boolean = false,
)

private fun CachedList.toEntry() = SessionListCache.Entry(
    sessions = sessions.map { it.toDomain() },
    hasMore = hasMore,
)

private fun CachedSession.toDomain() = Session(
    id = id,
    workspaceId = workspaceId,
    title = title,
    cwd = cwd,
    updatedAt = Instant.ofEpochMilli(updatedAt),
    isRunning = isRunning,
    isAwaitingInteraction = isAwaitingInteraction,
    isLastTurnInterrupted = isLastTurnInterrupted,
)

private fun List<Session>.toCachedList(hasMore: Boolean) = CachedList(
    sessions = map {
        CachedSession(
            id = it.id,
            workspaceId = it.workspaceId,
            title = it.title,
            cwd = it.cwd,
            updatedAt = it.updatedAt.toEpochMilli(),
            isRunning = it.isRunning,
            isAwaitingInteraction = it.isAwaitingInteraction,
            isLastTurnInterrupted = it.isLastTurnInterrupted,
        )
    },
    hasMore = hasMore,
)
