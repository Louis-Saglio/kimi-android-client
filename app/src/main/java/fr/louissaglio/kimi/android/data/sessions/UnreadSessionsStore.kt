package fr.louissaglio.kimi.android.data.sessions

import android.util.Log
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

/**
 * Sessions whose turn finished and that the user has not opened since. The server has
 * no unread concept: the app keeps these marks on the device, as the web client does.
 * Every method is blocking.
 */
class UnreadSessionsStore(
    private val dir: File,
    private val json: Json,
) {

    private val states = mutableMapOf<String, MutableStateFlow<Set<String>>>()

    @Synchronized
    fun unreadIds(serverKey: String): StateFlow<Set<String>> = stateFor(serverKey).asStateFlow()

    @Synchronized
    fun mark(serverKey: String, sessionId: String) {
        stateFor(serverKey).update { it + sessionId }
        save(serverKey)
    }

    @Synchronized
    fun clear(serverKey: String, sessionId: String) {
        stateFor(serverKey).update { it - sessionId }
        save(serverKey)
    }

    private fun stateFor(serverKey: String): MutableStateFlow<Set<String>> =
        states.getOrPut(serverKey) { MutableStateFlow(load(serverKey)) }

    private fun load(serverKey: String): Set<String> {
        val file = fileFor(serverKey)
        if (!file.isFile) return emptySet()
        val ids = runCatching { json.decodeFromString<Set<String>>(file.readText()) }.getOrNull()
        if (ids == null) {
            Log.w(TAG, "Deleting undecodable unread-sessions file ${file.name}")
            file.delete()
            return emptySet()
        }
        return ids
    }

    private fun save(serverKey: String) {
        runCatching {
            dir.mkdirs()
            fileFor(serverKey).writeText(json.encodeToString(states.getValue(serverKey).value))
        }.onFailure { Log.w(TAG, "Unread-sessions save failed", it) }
    }

    private fun fileFor(serverKey: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(serverKey.toByteArray(Charsets.UTF_8))
        return File(dir, hash.joinToString("") { "%02x".format(it) } + ".json")
    }

    private companion object {
        const val TAG = "UnreadSessionsStore"
    }
}
