package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.network.ApiClient
import fr.louissaglio.kimi.android.data.network.Envelope
import fr.louissaglio.kimi.android.data.network.toAckResult
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import fr.louissaglio.kimi.android.di.ApplicationScope
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A composer pick, applied to the session's main agent at once. */
sealed interface ProfilePick {
    /** A non-null [effort] is written with the model, in the same write. */
    data class Model(val alias: String, val effort: String? = null) : ProfilePick
    data class Effort(val effort: String) : ProfilePick
    /** A wire mode: `manual`, `auto` or `yolo`. */
    data class Permission(val mode: String) : ProfilePick
    data class Swarm(val on: Boolean) : ProfilePick
}

/**
 * Writes picks through `POST …/profile`. A write runs on the application scope, so it
 * lands even when the screen that made it is gone by then. The writes of a session go
 * out one at a time, in the order they were made, through a fair mutex that a send also
 * takes to wait for them.
 */
@Singleton
class SessionProfileWriter @Inject constructor(
    private val api: ApiClient,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val queues = ConcurrentHashMap<String, Mutex>()

    /** The write is queued before this first suspends, and [settings] is read once its
     * turn comes. Cancelling the caller stops the wait, not the write. On success the
     * server pushes an `agent` frame with the new settings to every subscriber. */
    suspend fun write(sessionId: String, pick: ProfilePick, settings: suspend () -> ServerSettings): Result<Unit> {
        val queue = queueOf(sessionId)
        return scope.async(start = CoroutineStart.UNDISPATCHED) {
            queue.withLock { post(settings(), sessionId, pick) }
        }.await()
    }

    /** Returns once every write made before the call has been answered. */
    suspend fun awaitWrites(sessionId: String) {
        queueOf(sessionId).withLock {}
    }

    private fun queueOf(sessionId: String): Mutex = queues.getOrPut(sessionId) { Mutex() }

    private suspend fun post(settings: ServerSettings, sessionId: String, pick: ProfilePick): Result<Unit> {
        val body = api.jsonBody {
            putJsonObject("agent_config") {
                when (pick) {
                    is ProfilePick.Model -> {
                        put("model", pick.alias)
                        pick.effort?.let { put("thinking", it) }
                    }
                    is ProfilePick.Effort -> put("thinking", pick.effort)
                    is ProfilePick.Permission -> put("permission_mode", pick.mode)
                    is ProfilePick.Swarm -> put("swarm_mode", pick.on)
                }
            }
        }
        return api.post(settings, "/api/v1/sessions/$sessionId/profile", body) { responseBody ->
            api.json.decodeFromString<Envelope<JsonObject>>(responseBody).toAckResult()
        }
    }
}
