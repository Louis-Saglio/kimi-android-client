package fr.louissaglio.kimi.android.data.chat

/** One pending approval of the session. [approvalId] is the interaction id; [summary]
 * is the card's argument preview ([ChatMessageMapper.summary]); [agentId] is the asking
 * agent; [plan] is an `ExitPlanMode` review's Markdown, which a plan review can lack
 * ([isPlanReview]). */
data class PendingApprovalRequest(
    val approvalId: String,
    val toolName: String,
    val summary: String,
    val agentId: String = MAIN_AGENT_ID,
    val plan: String? = null,
    val isPlanReview: Boolean = false,
)
