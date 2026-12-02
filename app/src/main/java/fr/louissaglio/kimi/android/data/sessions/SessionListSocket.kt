package fr.louissaglio.kimi.android.data.sessions

import android.util.Log
import fr.louissaglio.kimi.android.data.network.SocketStallWatchdog
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * The session list's WebSocket: open while the list is visible, it follows every
 * session through the server's global events, which reach every connection without
 * a subscription (docs/server-api.md → Global events). It sends nothing but pongs.
 *
 * [fr.louissaglio.kimi.android.data.chat.SessionSocket] has the same connection
 * machinery but follows one subscribed session.
 */
@Singleton
class SessionListSocket @Inject constructor(
    client: OkHttpClient,
    private val json: Json,
) {

    // Protocol pings keep NAT routes open; the server's own ping is answered in
    // handleFrame. The read timeout stays disabled: a stalled socket is the
    // watchdog's job.
    private val socketClient = client.newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    /**
     * One collection is one socket; cancelling the collection closes it. A drop
     * reconnects with a backoff from 1 s doubling to 30 s, and a successful reconnect
     * emits [SessionListEvent.Reconnected] once so the collector heals the gap over REST.
     */
    fun observe(settings: ServerSettings): Flow<SessionListEvent> = flow {
        val wsUrl = buildWsUrl(settings)
        if (wsUrl == null) {
            // The REST load owns the user-facing error for a bad URL.
            Log.w(TAG, "Invalid server URL; the list socket will not connect")
            return@flow
        }
        val clientId = "android_${UUID.randomUUID()}"
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            try {
                runConnection(
                    url = wsUrl.newBuilder().setQueryParameter("client_id", clientId).build(),
                    onOpen = {
                        // attempt > 0: this open follows a drop or a failed first
                        // attempt, so events were missed.
                        if (attempt > 0) emit(SessionListEvent.Reconnected)
                        attempt = 0
                    },
                    onEvent = { emit(it) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Session-list socket connection failed; scheduling reconnect", e)
            }
            delay(backoffMillis(attempt))
            attempt = (attempt + 1).coerceAtMost(MAX_BACKOFF_SHIFT)
        }
    }

    private sealed interface Signal {
        data object Opened : Signal
        data class Text(val text: String) : Signal
        data object Closed : Signal
        data class Failed(val cause: Throwable) : Signal
    }

    /**
     * Runs one socket connection until it closes or fails. Listener callbacks (OkHttp
     * threads) feed a channel consumed in this coroutine, so [onOpen]/[onEvent] run
     * sequentially on the collector's context.
     */
    private suspend fun FlowCollector<SessionListEvent>.runConnection(
        url: HttpUrl,
        onOpen: suspend () -> Unit,
        onEvent: suspend (SessionListEvent) -> Unit,
    ) {
        val signals = Channel<Signal>(Channel.UNLIMITED)
        // One watchdog per connection: its timer resets across reconnects by construction.
        val watchdog = SocketStallWatchdog(TAG)
        val webSocket = socketClient.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    signals.trySend(Signal.Opened)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    signals.trySend(Signal.Text(text))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                    signals.trySend(Signal.Closed)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    signals.trySend(Signal.Closed)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    signals.trySend(Signal.Failed(t))
                }
            },
        )
        try {
            while (true) {
                when (val signal = watchdog.receive(signals)) {
                    Signal.Opened -> {
                        watchdog.onOpen()
                        onOpen()
                    }
                    is Signal.Text -> handleFrame(webSocket, signal.text, onEvent)
                    Signal.Closed -> return
                    is Signal.Failed -> throw IOException("WebSocket failed", signal.cause)
                }
            }
        } finally {
            webSocket.cancel()
            signals.close()
        }
    }

    /** One bad frame must not kill the connection: parse failures are dropped. */
    private suspend fun handleFrame(
        webSocket: WebSocket,
        text: String,
        onEvent: suspend (SessionListEvent) -> Unit,
    ) {
        val frame = try {
            json.decodeFromString<SessionListWsFrame>(text)
        } catch (e: SerializationException) {
            Log.w(TAG, "Dropping malformed frame", e)
            return
        }
        if (frame.type != "ping") Log.d(TAG, "Frame '${frame.type}' ${frame.change ?: frame.kind ?: ""}")
        when (frame.type) {
            "ping" -> webSocket.send(PONG)
            "session" -> frame.toSessionEvent()?.let { onEvent(it) }
                ?: Log.w(TAG, "Dropping 'session' frame '${frame.change}' without a usable session")
            "config" -> onEvent(SessionListEvent.ConfigInvalidated)
            "invalidated" -> if (frame.kind == "models") onEvent(SessionListEvent.ConfigInvalidated)
            else -> Log.d(TAG, "Ignoring '${frame.type}' frame")
        }
    }

    private fun SessionListWsFrame.toSessionEvent(): SessionListEvent? {
        val session = session ?: return null
        return when (change) {
            "created", "restored" -> SessionListEvent.SessionAdded(session.toDomain())
            "updated" -> SessionListEvent.SessionUpdated(session.toDomain(), session.lastTurnOutcome)
            "archived", "deleted" -> SessionListEvent.SessionRemoved(session.id)
            else -> null
        }
    }

    private fun buildWsUrl(settings: ServerSettings): HttpUrl? =
        // OkHttp's HttpUrl holds only http/https; newWebSocket derives ws/wss itself.
        settings.serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegments("api/v1/ws")
            ?.build()

    private companion object {
        const val TAG = "SessionListSocket"
        const val PONG = """{"type":"pong"}"""
        const val MAX_BACKOFF_SHIFT = 5 // 1 s << 5 = 32 s, clamped to 30 s below

        fun backoffMillis(attempt: Int): Long = (1_000L shl attempt).coerceAtMost(30_000L)
    }
}
