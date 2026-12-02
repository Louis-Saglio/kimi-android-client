package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ApprovalDecision
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.PendingApprovalRequest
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

    /** The card clears on the server's `ended` frame, for our own decisions too, so a
     * failed POST leaves it up. */
    fun decide(decision: ApprovalDecision) {
        val approval = state().pendingApprovals.firstOrNull() ?: return
        scope().launch {
            chatRepository.postApprovalDecision(
                settingsRepository.current(), sessionId, approval.approvalId, decision,
            ).onFailure { error -> sendEffect(ChatViewModel.Effect.ApprovalFailed(error.toUserMessage())) }
        }
    }

    /** The session's pending approvals, in arrival order: the queue follows them. */
    fun onPending(pending: List<PendingApprovalRequest>) {
        updateState { it.copy(pendingApprovals = pending.map { approval -> approval.toPendingApproval() }) }
    }

    private fun PendingApprovalRequest.toPendingApproval() =
        ChatViewModel.PendingApproval(approvalId, toolName, summary, agentId, plan, isPlanReview)
}
