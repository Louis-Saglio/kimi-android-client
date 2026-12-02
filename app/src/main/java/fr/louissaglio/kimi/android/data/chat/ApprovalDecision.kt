package fr.louissaglio.kimi.android.data.chat

/** The answer to an approval request. */
sealed interface ApprovalDecision {
    data object Approve : ApprovalDecision

    /** The server remembers the call's rule for the rest of the session: for `Bash` the
     * exact command, for file tools the exact path, for most other tools the tool. */
    data object ApproveForSession : ApprovalDecision

    /** [feedback] reaches the model in the rejected call's result; null sends none. */
    data class Reject(val feedback: String? = null) : ApprovalDecision
}
