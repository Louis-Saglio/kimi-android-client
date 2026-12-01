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

private const val SESSION_OCCUPIED_CODE = 40931
private const val SESSION_STALE_CODE = 40932

/** No path here resubmits the prompt or touches the draft: the user's Retry is the
 * resubmission. */
internal class SendFailureRecovery(
    private val scope: () -> CoroutineScope,
    private val sessionsRepository: SessionsRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    private val resync: suspend () -> Result<Unit>,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
) {

    /** Only the second consecutive 40931 answer offers the takeover. */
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

    /** Success only clears the lock; the user decides when to retry. */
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
