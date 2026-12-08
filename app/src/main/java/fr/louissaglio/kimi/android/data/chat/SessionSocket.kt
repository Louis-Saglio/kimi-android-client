package fr.louissaglio.kimi.android.data.chat

import android.util.Log
import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.network.SocketStallWatchdog
import fr.louissaglio.kimi.android.data.parseOrNull
import fr.louissaglio.kimi.android.data.sessions.toDomain
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import fr.louissaglio.kimi.android.di.ApplicationScope
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * The session WebSocket (`/api/v1/ws`, docs/server-api.md → WebSocket): one connection
 * per session, shared by every screen that observes it, and the [SessionState] its
 * frames keep.
 *
 * Observing a session holds its connection: the first observer opens it, and it
 * closes [CLOSE_DELAY_MILLIS] after the last one leaves, so moving between the
 * screens of a session costs no reconnect. Another agent is parked as long after its
 * last observer leaves: still subscribed and its state kept, so a page stopped and
 * started again (rotation, a trip to the home screen) shows it at once. The connection outlives its observers on
 * purpose, which is why it runs on the application scope. A dropped connection
 * reconnects with backoff and subscribes again; the state stays meanwhile, the next
 * `turns` frame replaces the conversation, and the pending interactions the server
 * sends again after the subscribe replace the held ones.
 */
@Singleton
class SessionSocket @Inject constructor(
    client: OkHttpClient,
    private val json: Json,
    private val mapper: ChatMessageMapper,
    private val conversations: ConversationMapper,
    @ApplicationScope private val scope: CoroutineScope,
) {
    // The read timeout stays disabled so an idle stream is not cut (the shared client
    // sets 30 s for REST): a silent socket is the stall watchdog's job.
    private val socketClient = client.newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val sessions = ConcurrentHashMap<String, Session>()

    private val requestIds = AtomicLong()

    private val connectionIds = AtomicLong()

    /** The mutable fields are guarded by the instance's monitor. */
    private class Session {
        val state = MutableStateFlow(SessionState())

        /** Replay-less: a notice nobody observes is dropped, as the server does. */
        val notices = MutableSharedFlow<SessionNotice>(extraBufferCapacity = NOTICE_BUFFER)

        /** Replay-less, like [notices]. */
        val compactions = MutableSharedFlow<LiveCompaction>(extraBufferCapacity = NOTICE_BUFFER)

        /** Replay-less: a watcher subscribes before it sends `task.watch`, so the tail
         * chunk that follows the reply is never missed. */
        val taskOutputs = MutableSharedFlow<TaskOutputChunk>(extraBufferCapacity = OUTPUT_BUFFER)

        /** Null while no connection is open: a task watch dies with its connection. */
        val openConnection = MutableStateFlow<Long?>(null)

        var holders = 0

        /** Subscribed agents other than the main agent, which always is, by observer
         * count; a parked agent counts 0. */
        val agentHolders = HashMap<String, Int>()

        /** The pending unsubscribe of each parked agent. */
        val parked = HashMap<String, Job>()

        /** The settings of the latest holder: a reload connects with them. */
        var settings: ServerSettings? = null

        var connectionJob: Job? = null
        var closeJob: Job? = null
        var live: LiveConnection? = null

        /** Released while held: dropped once nothing holds it. */
        var evictWhenFree = false

        /** `turns` frames received per agent: an older page read across one of them
         * no longer joins the conversation. */
        val pagesReceived = HashMap<String, Int>()

        /** Ids of the interactions an `ended` frame closed, most recent last: a `pending`
         * frame of one of them arrives late and must not bring its card back. */
        val endedInteractions = LinkedHashSet<String>()
    }

    /** One open socket, its subscription commands and its task controls awaiting a
     * `response`, by `request_id`. */
    private class LiveConnection(val webSocket: WebSocket, val id: Long) {
        val subscriptions = ConcurrentHashMap<String, Subscription>()
        val controls = ConcurrentHashMap<String, PendingControl>()

        /**
         * Non-null while the server re-sends the session's pending interactions, which it
         * does right after every accepted `subscribe` and before any other frame: the
         * pending ids held before it that the re-sent frames have not named yet. The
         * first frame that is not an `interaction` ends the batch, and the ids left are
         * no longer pending. Touched by the frame loop only.
         */
        var unconfirmedInteractions: MutableSet<String>? = null
    }

    private enum class Subscription {
        /** The subscribe that opens the session on its connection. */
        Opening,
        AgentAdded,
        Unsubscribe,
    }

    /** A control's reply carries no `agent_id`: its task state is recorded for the
     * agent the control named. */
    private class PendingControl(val agentId: String, val reply: CompletableDeferred<CommandResponse>)

    private fun sessionOf(sessionId: String): Session = sessions.getOrPut(sessionId) { Session() }

    /**
     * The state of [sessionId], held while collected. Observing an [agentId] other
     * than the main agent subscribes it too, for as long as it is observed. The flow
     * never completes on its own: a session the server does not know shows as
     * [SessionState.failure].
     */
    fun observe(settings: ServerSettings, sessionId: String, agentId: String = MAIN_AGENT_ID): Flow<SessionState> = flow {
        val session = acquire(settings, sessionId, agentId)
        try {
            emitAll(session.state)
        } finally {
            letGo(sessionId, session, agentId)
        }
    }

    /** Like [observe] without receiving the state, until cancelled. */
    suspend fun hold(settings: ServerSettings, sessionId: String, agentId: String = MAIN_AGENT_ID): Nothing {
        val session = acquire(settings, sessionId, agentId)
        try {
            awaitCancellation()
        } finally {
            letGo(sessionId, session, agentId)
        }
    }

    fun observeNotices(sessionId: String): Flow<SessionNotice> = sessionOf(sessionId).notices.asSharedFlow()

    fun observeCompactions(sessionId: String): Flow<LiveCompaction> = sessionOf(sessionId).compactions.asSharedFlow()

    /**
     * Loads [agentId]'s conversation again after a failure: a failed session
     * connects again, a failed main conversation reconnects (the new subscribe
     * sends its `turns` page), another agent is subscribed again. Does nothing while
     * nothing holds the session.
     */
    fun reload(sessionId: String, agentId: String = MAIN_AGENT_ID) {
        val session = sessions[sessionId] ?: return
        synchronized(session) {
            session.state.update { state ->
                state.copy(
                    failure = null,
                    agents = state.agents[agentId]?.let { state.agents + (agentId to it.copy(loadFailure = null)) } ?: state.agents,
                )
            }
            val settings = session.settings
            if (session.holders == 0 || settings == null) return
            val live = session.live
            if (agentId != MAIN_AGENT_ID && live != null) {
                if (agentId in session.agentHolders) {
                    unsubscribe(live, sessionId, listOf(agentId))
                    subscribe(live, sessionId, listOf(agentId), Subscription.AgentAdded)
                }
                return
            }
            val previous = session.connectionJob
            previous?.cancel()
            session.connectionJob = scope.launch {
                previous?.join()
                connect(settings, sessionId, session)
            }
        }
    }

    /**
     * Reads the page before [agentId]'s first held turn with [fetch] and puts it ahead
     * of the held turns. Does nothing while the agent has no page, no older turn or a
     * read already running. A page that arrives after a `turns` frame is dropped: the
     * frame may have replaced the turns it was read for. An unknown agent (40401)
     * becomes the agent's [AgentState.loadFailure]; every failure is also returned.
     */
    suspend fun loadOlder(
        sessionId: String,
        agentId: String,
        fetch: suspend (beforeOrdinal: Int) -> Result<Conversation>,
    ): Result<Unit> {
        val session = sessions[sessionId] ?: return Result.success(Unit)
        val (beforeOrdinal, pages) = synchronized(session) {
            val agent = session.state.value.agents[agentId] ?: return Result.success(Unit)
            val first = agent.conversation?.takeIf { it.hasMore }?.turns?.firstOrNull()
            if (first == null || agent.loadingOlder) return Result.success(Unit)
            session.updateAgent(agentId) { it.copy(loadingOlder = true) }
            first.ordinal to session.pagesReceived[agentId]
        }
        var page: Result<Conversation>? = null
        try {
            page = fetch(beforeOrdinal)
            return page.map { }
        } finally {
            finishLoadingOlder(session, agentId, pages, page)
        }
    }

    /** A null [page] is a read that was cancelled. */
    private fun finishLoadingOlder(session: Session, agentId: String, pagesAtStart: Int?, page: Result<Conversation>?) {
        synchronized(session) {
            // An agent no longer subscribed is not brought back.
            if (agentId !in session.state.value.agents) return
            val older = page?.getOrNull()?.takeIf { session.pagesReceived[agentId] == pagesAtStart }
            val error = page?.exceptionOrNull()
            if (error != null) Log.w(TAG, "Older turns of agent '$agentId' failed to load", error)
            session.updateAgent(agentId) { agent ->
                agent.copy(
                    loadingOlder = false,
                    conversation = older?.let { agent.conversation?.withOlder(it) } ?: agent.conversation,
                    loadFailure = if (error is DataError.Api && error.code == SESSION_NOT_FOUND) error else agent.loadFailure,
                )
            }
        }
    }

    private fun acquire(settings: ServerSettings, sessionId: String, agentId: String): Session {
        synchronized(released) { released.remove(sessionId) }
        val session = sessionOf(sessionId)
        synchronized(session) {
            session.holders++
            session.settings = settings
            session.evictWhenFree = false
            session.closeJob?.cancel()
            session.closeJob = null
            if (agentId != MAIN_AGENT_ID) {
                session.parked.remove(agentId)?.cancel()
                val count = session.agentHolders[agentId]
                session.agentHolders[agentId] = (count ?: 0) + 1
                if (count == null) session.live?.let { subscribe(it, sessionId, listOf(agentId), Subscription.AgentAdded) }
            }
            if (session.connectionJob?.isActive != true) {
                // Cleared before the first value reaches the new holder.
                session.state.update { it.copy(failure = null) }
                session.connectionJob = scope.launch { connect(settings, sessionId, session) }
            }
        }
        return session
    }

    private fun letGo(sessionId: String, session: Session, agentId: String) {
        synchronized(session) {
            if (agentId != MAIN_AGENT_ID) {
                val count = ((session.agentHolders[agentId] ?: 1) - 1).coerceAtLeast(0)
                session.agentHolders[agentId] = count
                if (count == 0) session.parked[agentId] = scope.launch { unpark(sessionId, session, agentId) }
            }
            session.holders--
            if (session.holders == 0) {
                session.closeJob = scope.launch {
                    delay(CLOSE_DELAY_MILLIS)
                    synchronized(session) {
                        if (session.holders == 0) {
                            session.connectionJob?.cancel()
                            session.connectionJob = null
                            if (session.evictWhenFree) sessions.remove(sessionId, session)
                        }
                    }
                }
            }
        }
    }

    private suspend fun unpark(sessionId: String, session: Session, agentId: String) {
        delay(CLOSE_DELAY_MILLIS)
        synchronized(session) {
            if (session.agentHolders[agentId] != 0) return
            session.parked.remove(agentId)
            session.agentHolders.remove(agentId)
            session.live?.let { unsubscribe(it, sessionId, listOf(agentId)) }
            session.state.update { it.copy(agents = it.agents - agentId) }
        }
    }

    /**
     * The left sessions whose state is still kept, least recently used first: [release]
     * keeps the last [RETAINED_SESSIONS] of them, so the job screen of a recent
     * session's ended task still finds it, and drops the older ones whole.
     */
    private val released = LinkedHashSet<String>()

    /** Marks [sessionId] as left for good. Its state stays while it is among the most
     * recently left sessions; a session still held is dropped once let go. */
    fun release(sessionId: String) {
        val evicted = synchronized(released) {
            released.remove(sessionId)
            released.add(sessionId)
            buildList {
                while (released.size > RETAINED_SESSIONS) {
                    val eldest = released.first()
                    released.remove(eldest)
                    add(eldest)
                }
            }
        }
        evicted.forEach(::evict)
    }

    private fun evict(sessionId: String) {
        val session = sessions[sessionId] ?: return
        synchronized(session) {
            if (session.holders > 0) {
                session.evictWhenFree = true
                return
            }
            session.closeJob?.cancel()
            session.connectionJob?.cancel()
            session.parked.values.forEach { it.cancel() }
            sessions.remove(sessionId, session)
        }
    }

    private fun touch(sessionId: String) {
        synchronized(released) { if (released.remove(sessionId)) released.add(sessionId) }
    }

    /** Null until a `task.list`/`task` frame or a control reply names the task. */
    fun observeTask(sessionId: String, agentId: String, taskId: String): Flow<TaskState?> =
        sessionOf(sessionId).also { touch(sessionId) }.state
            .map { it.agents[agentId]?.tasks?.get(taskId) }
            .distinctUntilChanged()

    /**
     * Sends one task control (`{type, request_id, session_id, agent_id, task_id}`) and
     * awaits its `response`. A code-0 reply's task state is recorded before this
     * returns it. A non-zero code fails with [DataError.Api] (`40933` not movable to the
     * background, `40406` no such task…); no open connection or a connection dropped
     * mid-request fail with [DataError.Network]; no reply within [CONTROL_TIMEOUT_MILLIS]
     * fails with [DataError.NoReply].
     */
    suspend fun sendTaskControl(
        sessionId: String,
        control: TaskControl,
        agentId: String,
        taskId: String,
    ): Result<TaskState?> = sendControl(sessionId, control.wire, agentId, taskId)

    /**
     * Starts streaming a task's output (`task.watch`): one [TaskOutputChunk] holding the
     * last [tailBytes] after [sinceOffset], then every live chunk, all on
     * [observeTaskOutput], which must be collected first. The watch dies with the
     * connection ([observeConnection]); watch again with [sinceOffset] at the end of
     * what is held. Errors as [sendTaskControl] (`40406` unknown task, `50003` output
     * unreadable).
     */
    suspend fun watchTask(
        sessionId: String,
        agentId: String,
        taskId: String,
        sinceOffset: Long?,
        tailBytes: Int?,
    ): Result<TaskState?> = sendControl(sessionId, WATCH, agentId, taskId) {
        if (sinceOffset != null) put("since_offset", sinceOffset)
        if (tailBytes != null) put("tail_bytes", tailBytes)
    }

    /** Fire-and-forget: a leaving screen cannot wait for the reply. False when no
     * connection is open, which already ended the watch. */
    fun unwatchTask(sessionId: String, agentId: String, taskId: String): Boolean {
        val connection = sessions[sessionId]?.let { synchronized(it) { it.live } } ?: return false
        return connection.webSocket.send(controlFrame(UNWATCH, nextRequestId(), sessionId, agentId, taskId))
    }

    fun observeTaskOutput(sessionId: String, agentId: String, taskId: String): Flow<TaskOutputChunk> =
        sessionOf(sessionId).taskOutputs.filter { it.agentId == agentId && it.taskId == taskId }

    /** Every new id is a connection without the previous one's task watches. */
    fun observeConnection(sessionId: String): StateFlow<Long?> = sessionOf(sessionId).openConnection.asStateFlow()

    private suspend fun sendControl(
        sessionId: String,
        wire: String,
        agentId: String,
        taskId: String,
        extra: JsonObjectBuilder.() -> Unit = {},
    ): Result<TaskState?> {
        val connection = sessions[sessionId]?.let { synchronized(it) { it.live } }
            ?: return Result.failure(DataError.Network(IOException("The session socket is not connected")))
        val requestId = nextRequestId()
        val pending = PendingControl(agentId, CompletableDeferred())
        connection.controls[requestId] = pending
        return try {
            if (!connection.webSocket.send(controlFrame(wire, requestId, sessionId, agentId, taskId, extra))) {
                return Result.failure(DataError.Network(IOException("The session socket is closing")))
            }
            val response = withTimeoutOrNull(CONTROL_TIMEOUT_MILLIS) { pending.reply.await() }
                ?: return Result.failure(DataError.NoReply)
            if (response.code != 0) {
                Result.failure(DataError.Api(response.code, response.msg?.takeIf { it.isNotBlank() } ?: "$wire failed"))
            } else {
                Result.success(response.task?.toTaskState())
            }
        } catch (e: IOException) {
            Result.failure(DataError.Network(e))
        } finally {
            connection.controls.remove(requestId)
        }
    }

    private fun nextRequestId(): String = "r_${requestIds.incrementAndGet()}"

    private suspend fun connect(settings: ServerSettings, sessionId: String, session: Session) {
        val wsUrl = buildWsUrl(settings)
        if (wsUrl == null) {
            session.state.update { it.copy(failure = DataError.InvalidUrl) }
            return
        }
        session.state.update { it.copy(connection = SessionState.Connection.Connecting, failure = null) }
        val url = wsUrl.newBuilder().setQueryParameter("client_id", "android_${UUID.randomUUID()}").build()
        var attempt = 0
        try {
            while (true) {
                try {
                    val end = runConnection(url, sessionId, session, onSubscribed = { attempt = 0 })
                    if (end is ConnectionEnd.Refused) {
                        session.state.update { it.copy(failure = end.error) }
                        return
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "Session socket connection failed; scheduling reconnect", e)
                }
                session.state.update { it.copy(connection = SessionState.Connection.Reconnecting) }
                delay(backoffMillis(attempt))
                attempt = (attempt + 1).coerceAtMost(MAX_BACKOFF_SHIFT)
            }
        } finally {
            session.state.update { it.copy(connection = SessionState.Connection.Closed) }
        }
    }

    private sealed interface ConnectionEnd {
        data object Closed : ConnectionEnd

        /** The server refused the session for good: nothing is retried. */
        data class Refused(val error: DataError) : ConnectionEnd
    }

    private sealed interface Signal {
        data object Opened : Signal
        data class Text(val text: String) : Signal
        data object Closed : Signal
        data class Failed(val cause: Throwable) : Signal
    }

    /**
     * Runs one socket connection until it closes, fails, or the server does not know
     * the session. Listener callbacks (OkHttp threads) feed a channel consumed here, so
     * frames apply one at a time and in order. Inbound silence past the watchdog's
     * window fails the connection like a drop.
     */
    private suspend fun runConnection(
        url: HttpUrl,
        sessionId: String,
        session: Session,
        onSubscribed: () -> Unit,
    ): ConnectionEnd {
        // Unbounded: a burst only queues unparsed strings; applying a frame is cheap
        // and the rows are computed from the latest state at most every 100 ms.
        val signals = Channel<Signal>(Channel.UNLIMITED)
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
        val connection = LiveConnection(webSocket, connectionIds.incrementAndGet())
        try {
            while (true) {
                when (val signal = watchdog.receive(signals)) {
                    Signal.Opened -> {
                        watchdog.onOpen()
                        val agentIds = synchronized(session) {
                            session.live = connection
                            listOf(MAIN_AGENT_ID) + session.agentHolders.keys
                        }
                        session.openConnection.value = connection.id
                        subscribe(connection, sessionId, agentIds, Subscription.Opening)
                    }
                    is Signal.Text -> handleFrame(signal.text, sessionId, session, connection, onSubscribed)?.let { return it }
                    Signal.Closed -> return ConnectionEnd.Closed
                    is Signal.Failed -> throw IOException("WebSocket failed", signal.cause)
                }
            }
        } finally {
            synchronized(session) { if (session.live === connection) session.live = null }
            session.openConnection.compareAndSet(connection.id, null)
            // A control in flight on this socket gets no reply any more.
            connection.controls.values.forEach {
                it.reply.completeExceptionally(IOException("The session socket closed before the reply"))
            }
            webSocket.cancel()
            signals.close()
        }
    }

    private fun subscribe(connection: LiveConnection, sessionId: String, agentIds: List<String>, kind: Subscription) {
        val requestId = nextRequestId()
        connection.subscriptions[requestId] = kind
        connection.webSocket.send(subscriptionFrame(SUBSCRIBE, requestId, sessionId, agentIds))
    }

    private fun unsubscribe(connection: LiveConnection, sessionId: String, agentIds: List<String>) {
        val requestId = nextRequestId()
        connection.subscriptions[requestId] = Subscription.Unsubscribe
        connection.webSocket.send(subscriptionFrame(UNSUBSCRIBE, requestId, sessionId, agentIds))
    }

    /** One bad frame must not kill the connection: undecodable frames are dropped.
     * Returns how the connection ends, or null to keep reading. */
    private suspend fun handleFrame(
        text: String,
        sessionId: String,
        session: Session,
        connection: LiveConnection,
        onSubscribed: () -> Unit,
    ): ConnectionEnd? {
        val frame = try {
            json.decodeFromString<WsFrame>(text)
        } catch (e: SerializationException) {
            Log.w(TAG, "Dropping malformed frame", e)
            return null
        }
        if (frame.type != "interaction") session.endInteractionResend(connection)
        // Global events reach every connection and must never touch the session; a
        // frame without session_id (ping, response, global events) is let through.
        if (frame.sessionId != null && frame.sessionId != sessionId) return null
        when (frame.type) {
            "ping" -> connection.webSocket.send(PONG)
            "response" -> decodeFlat<CommandResponse>(frame.type, text)?.let { response ->
                return onResponse(response, session, connection, onSubscribed)
            }
            // A page that does not decode is a load failure: the reducer drops every
            // frame until a page arrives, so the screen would otherwise load forever.
            "turns" -> {
                val page = try {
                    json.decodeFromString<TurnsFrame>(text)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Undecodable 'turns' frame", e)
                    session.updateAgent(frame.agentId ?: MAIN_AGENT_ID) { it.copy(loadFailure = DataError.MalformedResponse(e)) }
                    return null
                }
                val turns = page.turns.map(conversations::toDomain)
                synchronized(session) {
                    session.pagesReceived[page.agentId] = (session.pagesReceived[page.agentId] ?: 0) + 1
                    session.updateAgent(page.agentId) {
                        it.copy(conversation = it.conversation.apply(ConversationFrame.Page(turns, page.hasMore)), loadFailure = null)
                    }
                }
            }
            "turn.started", "turn.ended" -> decodeFlat<TurnFrame>(frame.type, text)?.let { header ->
                header.turn?.let { session.applyConversation(header.agentId, ConversationFrame.TurnHeader(conversations.toDomain(it))) }
            }
            "turn.updated" -> decodeFlat<TurnFrame>(frame.type, text)?.let { update ->
                val turnId = update.turnId ?: return null
                session.applyConversation(
                    update.agentId,
                    ConversationFrame.TurnUpdated(turnId, update.step?.let(conversations::toDomain), update.retry?.let(conversations::toDomain)),
                )
            }
            "item.started", "item.ended" -> decodeFlat<ItemFrame>(frame.type, text)?.let { itemFrame ->
                val item = itemFrame.item?.let(conversations::item) ?: return null
                session.applyConversation(itemFrame.agentId, ConversationFrame.ItemUpserted(itemFrame.turnId, item))
                if (item is Item.Compaction && !item.running && item.outcome == Turn.Outcome.Completed) {
                    session.compactions.tryEmit(LiveCompaction(itemFrame.agentId, item))
                }
            }
            "item.updated" -> decodeFlat<ItemFrame>(frame.type, text)?.let { itemFrame ->
                val itemId = itemFrame.itemId ?: return null
                val set = itemFrame.set ?: return null
                session.applyConversation(itemFrame.agentId, ConversationFrame.ItemUpdated(itemFrame.turnId, itemId, conversations.toPatch(set)))
            }
            "item.delta" -> decodeFlat<ItemFrame>(frame.type, text)?.let { itemFrame ->
                val itemId = itemFrame.itemId ?: return null
                val field = conversations.deltaField(itemFrame.field) ?: return null
                val delta = itemFrame.delta ?: return null
                session.applyConversation(itemFrame.agentId, ConversationFrame.ItemDelta(itemFrame.turnId, itemId, field, delta))
            }
            "item.removed" -> decodeFlat<ItemFrame>(frame.type, text)?.let { itemFrame ->
                val itemId = itemFrame.itemId ?: return null
                session.applyConversation(itemFrame.agentId, ConversationFrame.ItemRemoved(itemFrame.turnId, itemId))
            }
            "turns.removed" -> decodeFlat<TurnsRemovedFrame>(frame.type, text)?.let { removed ->
                session.applyConversation(removed.agentId, ConversationFrame.TurnsRemoved(removed.turnIds.toSet()))
            }
            "turns.failed" -> decodeFlat<TurnsFailedFrame>(frame.type, text)?.let { failed ->
                Log.w(TAG, "Conversation of agent '${failed.agentId}' failed to load: ${failed.code} ${failed.msg}")
                session.updateAgent(failed.agentId) {
                    it.copy(loadFailure = DataError.Api(failed.code, failed.msg?.takeIf { msg -> msg.isNotBlank() } ?: "The conversation could not be loaded"))
                }
            }
            "notice" -> decodeFlat<NoticeFrame>(frame.type, text)?.let { dto ->
                val notice = conversations.toDomain(dto)
                session.notices.tryEmit(notice)
            }
            // `status` reads `idle` between two chained turns and while only detached work runs.
            "agent" -> decodeFlat<AgentStateFrame>(frame.type, text)?.let { agent ->
                session.updateAgent(agent.agentId) {
                    it.copy(
                        status = AgentStatus(
                            running = agent.status == "running",
                            compacting = agent.compacting,
                            model = agent.model?.takeIf { model -> model.isNotBlank() },
                            thinking = agent.thinking?.takeIf { thinking -> thinking.isNotBlank() },
                            permissionMode = agent.permissionMode?.takeIf { mode -> mode.isNotBlank() },
                            swarmMode = agent.swarmMode,
                            missingModel = agent.missingModel?.takeIf { model -> model.isNotBlank() },
                        ),
                    )
                }
            }
            // A frame without a positive limit says nothing: never a 0/0 ring.
            "context" -> decodeFlat<ContextFrame>(frame.type, text)?.let { context ->
                val used = context.contextTokens ?: return null
                val max = context.maxContextTokens?.takeIf { it > 0 } ?: return null
                session.updateAgent(context.agentId) { it.copy(contextUsage = ContextUsage(used, max)) }
            }
            "todo" -> decodeFlat<TodoFrame>(frame.type, text)?.let { todo ->
                session.updateAgent(todo.agentId) { it.copy(todos = todo.toTodos()) }
            }
            // `task.list` holds only the running tasks: a running task it no longer lists
            // ended unseen, and its outcome is unknown. An undecodable entry drops alone.
            "task.list" -> decodeFlat<TaskListFrame>(frame.type, text)?.let { list ->
                val listed = list.tasks.mapNotNull { it.toTaskState() }
                val listedIds = listed.mapTo(HashSet()) { it.taskId }
                session.updateAgent(list.agentId) { agent ->
                    val kept = agent.tasks.filterValues { !it.isRunning || it.taskId in listedIds }
                    agent.copy(tasks = kept + listed.associateBy { it.taskId })
                }
            }
            "task" -> {
                val owner = decodeFlat<TaskFrame>(frame.type, text)?.agentId
                val task = decodeFlat<TaskStateDto>(frame.type, text)?.toTaskState()
                if (owner != null && task != null) session.recordTask(owner, task)
            }
            "interaction" -> decodeFlat<InteractionFrame>(frame.type, text)?.let { interaction ->
                connection.unconfirmedInteractions?.remove(interaction.interactionId)
                mapper.toInteraction(interaction)?.let { session.applyInteraction(it) }
            }
            "session" -> decodeFlat<SessionFrame>(frame.type, text)?.session
                ?.takeIf { it.id == sessionId }
                ?.let { dto -> session.state.update { it.copy(session = dto.toDomain()) } }
            "task.output" -> decodeFlat<TaskOutputFrame>(frame.type, text)
                ?.let { session.taskOutputs.emit(TaskOutputChunk(it.agentId, it.taskId, it.offset, it.text)) }
            else -> Log.d(TAG, "Ignoring '${frame.type}' frame")
        }
        return null
    }

    /** The codes the server's web client also treats as final for a subscribe end
     * the connection for good; another refusal ends the attempt, and the reconnect
     * backs off. */
    private fun onResponse(
        response: CommandResponse,
        session: Session,
        connection: LiveConnection,
        onSubscribed: () -> Unit,
    ): ConnectionEnd? {
        val requestId = response.requestId ?: return null
        val subscription = connection.subscriptions.remove(requestId)
        if (subscription != null) {
            when {
                response.code == 0 -> {
                    if (subscription == Subscription.Opening) {
                        onSubscribed()
                        session.state.update { it.copy(connection = SessionState.Connection.Open) }
                    }
                    if (subscription != Subscription.Unsubscribe) {
                        val held = session.state.value
                        connection.unconfirmedInteractions =
                            (held.approvals.map { it.approvalId } + held.questions.map { it.questionId }).toHashSet()
                    }
                }
                subscription != Subscription.Opening ->
                    Log.w(TAG, "$subscription refused: ${response.code} ${response.msg}")
                response.code == SESSION_NOT_FOUND -> return ConnectionEnd.Refused(DataError.SessionNotFound)
                response.code in FINAL_SUBSCRIBE_CODES -> {
                    Log.w(TAG, "subscribe refused for good: ${response.code} ${response.msg}")
                    return ConnectionEnd.Refused(
                        DataError.Api(response.code, response.msg?.takeIf { it.isNotBlank() } ?: "The server refused the session"),
                    )
                }
                else -> throw IOException("subscribe refused: ${response.code} ${response.msg}")
            }
            return null
        }
        val pending = connection.controls[requestId]
        if (pending == null) {
            Log.d(TAG, "Dropping 'response' for unknown request '$requestId'")
            return null
        }
        val task = response.task?.toTaskState()
        if (response.code == 0 && task != null) session.recordTask(pending.agentId, task)
        pending.reply.complete(response)
        return null
    }

    private fun Session.updateAgent(agentId: String, transform: (AgentState) -> AgentState) {
        state.update { it.copy(agents = it.agents + (agentId to transform(it.agent(agentId)))) }
    }

    private fun Session.applyConversation(agentId: String, frame: ConversationFrame) {
        updateAgent(agentId) { agent ->
            val conversation = agent.conversation.apply(frame)
            if (conversation === agent.conversation) agent else agent.copy(conversation = conversation)
        }
    }

    private fun Session.recordTask(agentId: String, task: TaskState) =
        updateAgent(agentId) { it.copy(tasks = it.tasks + (task.taskId to task)) }

    private fun Session.applyInteraction(change: InteractionChange) {
        synchronized(this) {
            if (change is InteractionChange.Ended) {
                endedInteractions.add(change.interactionId)
                if (endedInteractions.size > ENDED_INTERACTIONS_KEPT) endedInteractions.remove(endedInteractions.first())
            } else if (change.interactionId in endedInteractions) {
                return
            }
            state.update { it.applying(change) }
        }
    }

    /** Closes the cards of the interactions the re-sent batch did not name, once it ends. */
    private fun Session.endInteractionResend(connection: LiveConnection) {
        val stale = connection.unconfirmedInteractions ?: return
        connection.unconfirmedInteractions = null
        if (stale.isEmpty()) return
        state.update { held ->
            held.copy(
                approvals = held.approvals.filterNot { it.approvalId in stale },
                questions = held.questions.filterNot { it.questionId in stale },
            )
        }
    }

    private fun SessionState.applying(change: InteractionChange): SessionState = when (change) {
        is InteractionChange.ApprovalPending -> copy(approvals = approvals.upserted(change.approval) { it.approvalId })
        is InteractionChange.QuestionPending -> copy(questions = questions.upserted(change.question) { it.questionId })
        is InteractionChange.Ended -> copy(
            approvals = approvals.filterNot { it.approvalId == change.interactionId },
            questions = questions.filterNot { it.questionId == change.interactionId },
        )
    }

    /** In place: a request sent again must neither double nor move behind newer ones. */
    private inline fun <T> List<T>.upserted(value: T, id: (T) -> String): List<T> {
        val index = indexOfFirst { id(it) == id(value) }
        return if (index < 0) this + value else toMutableList().also { it[index] = value }
    }

    private inline fun <reified T> decodeFlat(type: String, text: String): T? =
        parseOrNull(onFailure = { e -> Log.w(TAG, "Dropping undecodable '$type' frame", e) }) {
            json.decodeFromString<T>(text)
        }

    private fun buildWsUrl(settings: ServerSettings): HttpUrl? =
        // OkHttp's HttpUrl holds only http/https; newWebSocket derives ws/wss itself.
        settings.serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegments("api/v1/ws")
            ?.build()

    private fun subscriptionFrame(type: String, requestId: String, sessionId: String, agentIds: List<String>): String =
        buildJsonObject {
            put("type", type)
            put("request_id", requestId)
            put("session_id", sessionId)
            put("agent_ids", buildJsonArray { agentIds.forEach { add(it) } })
        }.toString()

    /** [extra] adds a control's own fields (`task.watch`'s offsets). */
    private fun controlFrame(
        wire: String,
        requestId: String,
        sessionId: String,
        agentId: String,
        taskId: String,
        extra: JsonObjectBuilder.() -> Unit = {},
    ): String = buildJsonObject {
        put("type", wire)
        put("request_id", requestId)
        put("session_id", sessionId)
        put("agent_id", agentId)
        put("task_id", taskId)
        extra()
    }.toString()

    private companion object {
        const val TAG = "SessionSocket"
        const val MAX_BACKOFF_SHIFT = 5 // 1 s << 5 = 32 s, clamped to 30 s below

        const val CONTROL_TIMEOUT_MILLIS = 15_000L

        const val CLOSE_DELAY_MILLIS = 5_000L

        /** Left sessions whose state [release] keeps: enough to go back to the last few
         * sessions' ended tasks, bounded however many sessions are opened. */
        const val RETAINED_SESSIONS = 5

        const val SESSION_NOT_FOUND = 40401

        /** Malformed subscribe, wire version too low. */
        val FINAL_SUBSCRIBE_CODES = setOf(40001, 40930)

        const val SUBSCRIBE = "subscribe"
        const val UNSUBSCRIBE = "unsubscribe"
        const val WATCH = "task.watch"
        const val UNWATCH = "task.unwatch"
        const val PONG = """{"type":"pong"}"""

        /** Output chunks buffered per session before the frame loop waits on a slow
         * watcher. */
        const val OUTPUT_BUFFER = 64

        const val NOTICE_BUFFER = 8

        /** As many ended interactions as the server remembers. */
        const val ENDED_INTERACTIONS_KEPT = 256

        fun backoffMillis(attempt: Int): Long = (1_000L shl attempt).coerceAtMost(30_000L)
    }
}
