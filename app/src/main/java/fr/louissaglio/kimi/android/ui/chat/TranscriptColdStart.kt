package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.AGENT_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.MAIN_AGENT_ID
import fr.louissaglio.kimi.android.data.chat.MessagePage
import fr.louissaglio.kimi.android.data.chat.PromptQueue
import fr.louissaglio.kimi.android.data.chat.TranscriptFrame
import fr.louissaglio.kimi.android.data.chat.TranscriptPage
import fr.louissaglio.kimi.android.data.chat.TranscriptTurn
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.di.MainImmediateDispatcher
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The REST cold start of the sub-agent page's classes: the newest history page, the
 * main agent's newest transcript turns (with the session's roster and pending
 * interactions) and the prompt queue, fetched once per session until [forget]. The
 * chat does not use it: its conversation arrives with the session socket's `turns`
 * frame.
 *
 * A failed fetch is forgotten, so the next [sync] retries. [forget] cancels a fetch
 * still in flight: it applies nothing, and whoever awaits it gets an [Interrupted]
 * failure.
 */
@Singleton
class TranscriptColdStart @Inject constructor(
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    // Provider-lazy: the store takes the cold start directly, so the reverse edge
    // must resolve at runtime, not at graph construction.
    private val subagentStore: Provider<SubagentStreamStore>,
    @MainImmediateDispatcher private val mainDispatcher: CoroutineDispatcher,
) {

    /** The failure of a fetch [forget] cancelled, as seen by a caller still awaiting it
     * (the caller itself is not cancelled, so it must not see a CancellationException). */
    class Interrupted(cause: CancellationException) : Exception("Loading was interrupted — retry", cause)

    /** The chat-side cold-start state: the history page, the main transcript page (its
     * [TranscriptPage.runningTurn], pending interactions and prompt entities) and the
     * prompt queue. */
    data class Bundle(
        val messages: MessagePage,
        val transcript: TranscriptPage,
        val queue: PromptQueue,
    ) {
        /** The main agent's in-flight turn, seeded as live rows until live ops take over. */
        val runningTurn: TranscriptTurn?
            get() = transcript.runningTurn

        /** Mid-turn: a running turn, or a prompt the queue reports active. */
        val busy: Boolean
            get() = runningTurn != null || queue.active != null
    }

    /** The outcome of [sync]; [resync] always fetches and always returns the bundle. */
    sealed interface Outcome {
        /** This call created the fetch: the caller (a ChatViewModel) applies the bundle. */
        data class Fresh(val bundle: Bundle) : Outcome

        /** The session already synced since it was last left: nothing to re-apply here
         * (the sub-agent store kept its records and links; a chat that needs rows
         * calls [resync]). */
        data object AlreadyFresh : Outcome
    }

    // Lazy: the injected dispatcher is only touched once a fetch starts.
    private val scope by lazy { CoroutineScope(SupervisorJob() + mainDispatcher) }

    // sessionId → the cold-start fetch (in-flight or done), valid until the session
    // is left ([forget]) or a forced re-fetch lands ([resync]). The shared
    // Deferred lives on [scope]: a caller's cancellation (a socket-gate flip) never
    // cancels the fetch for the others. A FAILED fetch is removed — it never counts
    // as fresh, so the next call retries. All map access is Main-confined.
    private val coldStarts = mutableMapOf<String, Deferred<Result<Bundle>>>()

    /** The cold-start entry point: the first caller per session (since it was last
     * left) fetches; concurrent and later callers join the same fetch. */
    suspend fun sync(sessionId: String): Result<Outcome> {
        val running = coldStarts[sessionId]
        if (running != null) return awaitFetch(sessionId, running).map { Outcome.AlreadyFresh }
        val deferred = scope.async { fetchAndApply(sessionId) }
        coldStarts[sessionId] = deferred
        return awaitFetch(sessionId, deferred).map { Outcome.Fresh(it) }
    }

    /** Forgets the session's cold start called from
     * [SubagentStreamStore.release] — the session-left signal — so the next entry
     * re-fetches instead of reusing a state that predates everything that happened
     * while the session was away. A fetch still in flight is cancelled: applied late,
     * it would re-create store records of the session just
     * released. */
    fun forget(sessionId: String) {
        coldStarts.remove(sessionId)?.cancel()
    }

    /** The forced re-fetch: always fetches and becomes the session's cold-start state. */
    suspend fun resync(sessionId: String): Result<Bundle> {
        val deferred = scope.async { fetchAndApply(sessionId) }
        coldStarts[sessionId] = deferred
        return awaitFetch(sessionId, deferred)
    }

    private suspend fun awaitFetch(sessionId: String, fetch: Deferred<Result<Bundle>>): Result<Bundle> {
        val result = try {
            fetch.await()
        } catch (e: CancellationException) {
            // Either this caller was cancelled (rethrown here) or [forget] cancelled the
            // shared fetch under a caller that still wants a result: a failure for it.
            currentCoroutineContext().ensureActive()
            Result.failure(Interrupted(e))
        }
        if (result.isFailure && coldStarts[sessionId] === fetch) coldStarts.remove(sessionId)
        return result
    }

    /** The three reads in parallel, then the roster and the `Agent`-call mining into
     * the sub-agent store. */
    private suspend fun fetchAndApply(sessionId: String): Result<Bundle> {
        val settings = settingsRepository.current()
        val bundle = try {
            // A failed read throws out of its async, which cancels the two siblings at
            // once (their GETs abort — ApiClient), so the error does not wait for the
            // slowest read.
            coroutineScope {
                val messages = async { chatRepository.getMessages(settings, sessionId).orFailRead() }
                val transcript = async {
                    chatRepository.getTranscript(settings, sessionId, MAIN_AGENT_ID, beforeTurn = null, pageSize = TRANSCRIPT_TURNS)
                        .orFailRead()
                }
                val queue = async { chatRepository.getPromptQueue(settings, sessionId).orFailRead() }
                Bundle(messages.await(), transcript.await(), queue.await())
            }
        } catch (e: ReadFailed) {
            return Result.failure(e.error)
        }
        // Forgotten after the reads returned: apply nothing.
        currentCoroutineContext().ensureActive()
        val store = subagentStore.get()
        store.applyRoster(sessionId, bundle.transcript.agents)
        mineAgentCalls(bundle).forEach { call ->
            // The miner filters on AGENT_TOOL_NAME, so the call is always a plain
            // `Agent` one — AgentSwarm calls are mined by ChatViewModel only
            store.applyAgentCall(
                sessionId, call.toolCallId, call.argsJson, call.resultText, call.rowStatus,
                toolName = AGENT_TOOL_NAME,
            )
        }
        return Result.success(bundle)
    }

    /** Carries one read's [Result] failure out of its `async`, so [coroutineScope]
     * fails fast; unwrapped right outside it. */
    private class ReadFailed(val error: Throwable) : Exception(error)

    private fun <T> Result<T>.orFailRead(): T = getOrElse { throw ReadFailed(it) }

    /** One mined `Agent` call: [argsJson] verbatim from the carrier, [resultText]
     * null while no result exists (running), [rowStatus] the row-level outcome. */
    private data class MinedAgentCall(
        val toolCallId: String,
        val argsJson: String,
        val resultText: String?,
        val rowStatus: ToolStatus,
    )

    /** The cold start's `Agent` calls the newest
     * messages page carries the calls and their committed results; the running turn's
     * tool frames the in-flight ones (verbatim args, a settled frame's output). Older
     * pages are deliberately NOT mined: a call that scrolled past the newest page
     * belongs to a finished run whose result marker already carries the metadata. */
    private fun mineAgentCalls(bundle: Bundle): List<MinedAgentCall> {
        val results = mutableMapOf<String, ChatMessage.Part.ToolResult>()
        bundle.messages.items.forEach { message ->
            message.parts.filterIsInstance<ChatMessage.Part.ToolResult>().forEach { results[it.toolCallId] = it }
        }
        val calls = mutableListOf<MinedAgentCall>()
        bundle.messages.items.forEach { message ->
            message.parts.filterIsInstance<ChatMessage.Part.ToolUse>()
                .filter { it.toolName == AGENT_TOOL_NAME }
                .forEach { use ->
                    val result = results[use.toolCallId]
                    calls += MinedAgentCall(
                        toolCallId = use.toolCallId,
                        argsJson = use.input,
                        resultText = result?.output?.ifBlank { null },
                        rowStatus = when {
                            result == null -> ToolStatus.Running
                            result.isError -> ToolStatus.Error
                            else -> ToolStatus.Done
                        },
                    )
                }
        }
        val mined = calls.mapTo(HashSet()) { it.toolCallId }
        bundle.runningTurn?.steps.orEmpty()
            .flatMap { it.frames }
            .filterIsInstance<TranscriptFrame.Tool>()
            .filter { it.name == AGENT_TOOL_NAME && it.toolCallId !in mined }
            .forEach { tool ->
                calls += MinedAgentCall(
                    toolCallId = tool.toolCallId,
                    argsJson = tool.args?.toString().orEmpty(),
                    resultText = if (tool.running) null else tool.output.ifBlank { null },
                    rowStatus = when {
                        tool.running -> ToolStatus.Running
                        tool.failed -> ToolStatus.Error
                        else -> ToolStatus.Done
                    },
                )
            }
        return calls
    }

    private companion object {
        /** Turns of the cold start's transcript page: only the newest one is read (its
         * running state, steps and frames); the global state ships with any page. */
        const val TRANSCRIPT_TURNS = 1
    }
}
