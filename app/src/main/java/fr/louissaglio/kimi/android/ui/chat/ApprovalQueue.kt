package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.PendingApprovalRequest
import fr.louissaglio.kimi.android.data.chat.SessionEvent
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Holds no state of its own: it updates [ChatViewModel.UiState.pendingApprovals]. */
internal class ApprovalQueue(
    private val scope: () -> CoroutineScope,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    private val state: () -> ChatViewModel.UiState,
    private val updateState: ((ChatViewModel.UiState) -> ChatViewModel.UiState) -> Unit,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
) {

    /** Bumped on every approval event, so a cold-start apply racing the stream drops. */
    private val seedGuard = SeedGuard()

    /** The card clears on the server's `ended` frame, for our own decisions too, so a
     * failed POST leaves it up. */
    fun decide(approved: Boolean) {
        val approval = state().pendingApprovals.firstOrNull() ?: return
        scope().launch {
            chatRepository.postApprovalDecision(
                settingsRepository.current(), sessionId, approval.approvalId, approved,
            ).onFailure { error -> sendEffect(ChatViewModel.Effect.ApprovalFailed(error.toUserMessage())) }
        }
    }

    fun onRequested(event: SessionEvent.ApprovalRequested) {
        seedGuard.bump()
        val approval = event.toPendingApproval()
        updateState {
            // In place: the post-ack re-send of a request the reset already queued
            // must neither double it nor move it behind newer ones.
            val queue = it.pendingApprovals
            it.copy(
                pendingApprovals = if (queue.any { a -> a.approvalId == event.approvalId }) {
                    queue.map { a -> if (a.approvalId == event.approvalId) approval else a }
                } else {
                    queue + approval
                },
            )
        }
    }

    /** Arrives before the server re-sends the pending request frames. */
    fun onReset(event: SessionEvent.ApprovalsReset) {
        seedGuard.bump()
        updateState { it.copy(pendingApprovals = event.pending.toQueue()) }
    }

    fun onResolved(event: SessionEvent.ApprovalResolved) {
        seedGuard.bump()
        updateState {
            it.copy(pendingApprovals = it.pendingApprovals.filterNot { a -> a.approvalId == event.approvalId })
        }
    }

    fun captureEvents(): Int = seedGuard.capture()

    /** The only REST read of the approvals: replacing the queue heals a decision
     * missed with the stream. */
    fun applyColdStart(pending: List<PendingApprovalRequest>, eventsAtFetch: Int) {
        if (seedGuard.isStale(eventsAtFetch)) return
        updateState { it.copy(pendingApprovals = pending.toQueue()) }
    }

    private fun PendingApprovalRequest.toPendingApproval() =
        ChatViewModel.PendingApproval(approvalId, toolName, summary, agentId, plan)

    private fun SessionEvent.ApprovalRequested.toPendingApproval() =
        ChatViewModel.PendingApproval(approvalId, toolName, summary, agentId, plan)

    private fun List<PendingApprovalRequest>.toQueue() =
        map { it.toPendingApproval() }.distinctBy { it.approvalId }
}
