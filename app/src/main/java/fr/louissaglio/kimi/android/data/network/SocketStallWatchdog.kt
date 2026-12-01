package fr.louissaglio.kimi.android.data.network

import android.util.Log
import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeout

/**
 * A subscribed socket can stall silently, without close frame, events or heartbeat
 * pings, and with the read timeout disabled it stays "connected" forever. The server
 * pings every `heartbeat_ms` and closes after about two silent cycles, so three cycles
 * of inbound silence is a stall, thrown as an ordinary connection failure.
 *
 * One instance per connection: each connection gets its own server_hello.
 */
internal class SocketStallWatchdog(private val tag: String) {

    private var heartbeatMs = DEFAULT_HEARTBEAT_MS
    private var armed = false

    /** The connect phase is covered by the connect timeout, not by this watchdog. */
    fun onOpen() {
        armed = true
    }

    fun onServerHello(heartbeatMs: Long) {
        if (heartbeatMs > 0) this.heartbeatMs = heartbeatMs
    }

    /** Every inbound frame, a heartbeat ping included, restarts the window. */
    suspend fun <T> receive(signals: ReceiveChannel<T>): T {
        if (!armed) return signals.receive()
        val timeoutMs = heartbeatMs * STALL_FACTOR
        return try {
            withTimeout(timeoutMs) { signals.receive() }
        } catch (e: TimeoutCancellationException) {
            // Tells a client-side stall apart from a server close in field reports.
            Log.w(tag, "No inbound frame for $timeoutMs ms; treating the socket as dropped")
            throw IOException("stalled socket: no inbound frame for $timeoutMs ms")
        }
    }

    private companion object {
        // The protocol default until server_hello gives one: docs/server-api.md → Heartbeat.
        const val DEFAULT_HEARTBEAT_MS = 10_000L
        const val STALL_FACTOR = 3L
    }
}
