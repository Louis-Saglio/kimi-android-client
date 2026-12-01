package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.sessions.SessionsRepository
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Cross-process occupancy errors (2.3.0, docs/server-api.md — tickets 168/169). */
private const val SESSION_OCCUPIED_CODE = 40931
private const val SESSION_STALE_CODE = 40932

/**
 * What a refused send does next (tickets 168/169; the [QuestionWizard] collaborator
 * pattern). The composer draft and attachments are never touched here, and no path
 * resubmits the prompt — the user's explicit Retry is always the resubmission.
 *
 * - 40931 `SESSION_OCCUPIED`: explain the conflict, naming the holder's
 *   `clientDisplayName` when the envelope carries it (fallback: the server's own
 *   message). Never reload, never take over automatically; the second consecutive
 *   answer offers the takeover.
 * - 40932 `SESSION_STALE`: reload the session, rebuild the chat with [resync], then
 *   tell the user to retry. A failed step reports itself and keeps the draft.
 * - Anything else is [ChatViewModel.Effect.SendFailed], the Retry snackbar.
 */
internal class SendFailureRecovery(
    private val scope: () -> CoroutineScope,
    private val sessionsRepository: SessionsRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    /** Rebuilds the chat from the server after a `:reload`. */
    private val resync: suspend () -> Result<Unit>,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
) {

    /** Consecutive 40931 answers on the composer's send path (ticket 169): only the
     * SECOND one offers the takeover, so the count resets on a successful send, on any
     * other failure, and after a takeover. */
    private var occupiedFailureStreak = 0

    private var takeoverInFlight = false

    fun onSendSucceeded() {
        occupiedFailureStreak = 0
    }

    suspend fun onSendFailed(error: Throwable) {
        val api = error as? DataError.Api
        when (api?.code) {
            SESSION_OCCUPIED_CODE -> {
                occupiedFailureStreak++
                sendEffect(
                    ChatViewModel.Effect.SessionOccupied(
                        message = occupiedMessage(api),
                        canTakeOver = occupiedFailureStreak >= 2,
                    ),
                )
            }
            SESSION_STALE_CODE -> {
                occupiedFailureStreak = 0
                recoverStaleSession()
            }
            else -> {
                occupiedFailureStreak = 0
                sendEffect(ChatViewModel.Effect.SendFailed(error.toUserMessage()))
            }
        }
    }

    /**
     * Ticket 169's explicit takeover: one `sessions/{id}:takeover` POST, never a prompt
     * POST. Success only clears the lock; the user decides when to retry. Failure is
     * surfaced and the draft stays put.
     */
    fun onTakeOver() {
        if (takeoverInFlight) return
        takeoverInFlight = true
        scope().launch {
            try {
                sessionsRepository.takeoverSession(settingsRepository.current(), sessionId)
                    .onSuccess {
                        occupiedFailureStreak = 0
                        sendEffect(
                            ChatViewModel.Effect.TakeoverSucceeded("The session lock was released. Send when ready."),
                        )
                    }
                    .onFailure { error ->
                        sendEffect(
                            ChatViewModel.Effect.SessionRecoveryFailed(
                                "Could not take over the session: ${error.toUserMessage()}",
                            ),
                        )
                    }
            } finally {
                takeoverInFlight = false
            }
        }
    }

    /** "This session is in use by Kimi Code CLI." — the holder's display name from
     * the 40931 `details.holder`, else the server's own sentence (ticket 169). */
    private fun occupiedMessage(error: DataError.Api): String {
        val holder = error.details
            ?.get("holder")
            ?.let { it as? JsonObject }
            ?.get("clientDisplayName")
            ?.jsonPrimitive
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
        return if (holder != null) {
            "This session is in use by $holder. Close it there, then retry."
        } else {
            error.toUserMessage()
        }
    }

    /** The 40932 recovery (ticket 168): one `:reload`, then one [resync]. The prompt is
     * NOT resubmitted; a failure at either step reports itself and the draft stays in
     * the composer. */
    private suspend fun recoverStaleSession() {
        sessionsRepository.reloadSession(settingsRepository.current(), sessionId)
            .onFailure { error ->
                sendEffect(
                    ChatViewModel.Effect.SessionRecoveryFailed(
                        "The session changed elsewhere and could not be reloaded: ${error.toUserMessage()}",
                    ),
                )
            }
            .onSuccess {
                resync()
                    .onSuccess {
                        sendEffect(
                            ChatViewModel.Effect.SessionReloaded(
                                "The session was reloaded. Review the chat, then retry your message.",
                            ),
                        )
                    }
                    .onFailure { error ->
                        sendEffect(
                            ChatViewModel.Effect.SessionRecoveryFailed(
                                "The session was reloaded, but the chat could not resync: ${error.toUserMessage()}",
                            ),
                        )
                    }
            }
    }
}
