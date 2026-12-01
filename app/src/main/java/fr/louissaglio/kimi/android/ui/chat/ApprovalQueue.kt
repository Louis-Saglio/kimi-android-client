package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.PendingApprovalRequest
import fr.louissaglio.kimi.android.data.chat.SessionEvent
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The approval card's queue (the [QuestionWizard] collaborator pattern): the pending
 * permission requests in arrival order and the Allow/Deny decision on its head. A
 * logic holder, not a second state source:
 * [ChatViewModel.UiState.pendingApprovals] stays the single state holder.
 */
internal class ApprovalQueue(
    private val scope: () -> CoroutineScope,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    private val state: () -> ChatViewModel.UiState,
    private val updateState: ((ChatViewModel.UiState) -> ChatViewModel.UiState) -> Unit,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
) {

    /** Bumped on every approval event (request, end, the ack's reset), so a cold-start
     * apply racing the live stream drops its stale queue replace. */
    private val seedGuard = SeedGuard()

    /** Decides the head of the queue (arrival order). The card clears on the server's
     * `ended` interaction frame — for our own decisions too (ticket 171) — so a failed
     * POST leaves the card up and only reports the error. */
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
            // Deduped by interaction id, in place: the post-ack re-send of a request
            // the reset already queued must neither double it nor move it behind
            // newer ones.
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

    /** An accepted subscribe (ticket 171): the queue becomes the reset snapshots'
     * pending approvals before the server's re-sent pending frames land. */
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

    /** Guard capture for [applyColdStart]: taken when the cold-start fetch starts. */
    fun captureEvents(): Int = seedGuard.capture()

    /** The transcript's pending interactions are the only REST read of the approvals:
     * they REPLACE the queue (a decision missed with the stream heals here), unless a
     * live approval event overtook the fetch. */
    fun applyColdStart(pending: List<PendingApprovalRequest>, eventsAtFetch: Int) {
        if (seedGuard.isStale(eventsAtFetch)) return
        updateState { it.copy(pendingApprovals = pending.toQueue()) }
    }

    // The one approval-card mapping, for both carriers (the transcript's and the
    // reset's pending requests, the live request frame).
    private fun PendingApprovalRequest.toPendingApproval() =
        ChatViewModel.PendingApproval(approvalId, toolName, summary, agentId, plan)

    private fun SessionEvent.ApprovalRequested.toPendingApproval() =
        ChatViewModel.PendingApproval(approvalId, toolName, summary, agentId, plan)

    private fun List<PendingApprovalRequest>.toQueue() =
        map { it.toPendingApproval() }.distinctBy { it.approvalId }
}
