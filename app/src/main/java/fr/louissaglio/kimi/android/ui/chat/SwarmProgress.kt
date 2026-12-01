package fr.louissaglio.kimi.android.ui.chat

internal enum class SwarmAggregateStatus { Running, Failed, Cancelled, Completed }

/** [expectedTotal] comes from the call's args, so it is known before every member has
 * spawned. */
internal data class SwarmProgress(
    val queued: Int,
    val working: Int,
    val suspended: Int,
    val completed: Int,
    val failed: Int,
    val cancelled: Int,
    val expectedTotal: Int?,
    val toolRunning: Boolean,
    /** Null when the members differ or any member's model or effort is unknown. */
    val modelLine: String?,
) {
    val members: Int get() = queued + working + suspended + completed + failed + cancelled

    val total: Int get() = maxOf(members, expectedTotal ?: 0)

    val done: Int get() = completed + failed + cancelled

    val inProgress: Int get() = queued + working + suspended

    val status: SwarmAggregateStatus
        get() = when {
            inProgress > 0 || toolRunning -> SwarmAggregateStatus.Running
            failed > 0 -> SwarmAggregateStatus.Failed
            cancelled > 0 && completed == 0 -> SwarmAggregateStatus.Cancelled
            else -> SwarmAggregateStatus.Completed
        }

    val subtitle: String
        get() = if (status == SwarmAggregateStatus.Running) {
            "$inProgress in progress"
        } else {
            buildString {
                append("$completed completed · $failed failed")
                if (cancelled > 0) append(" · $cancelled cancelled")
            }
        }

    val countsLine: String
        get() = buildList {
            if (queued > 0) add("$queued queued")
            if (working > 0) add("$working working")
            if (suspended > 0) add("$suspended suspended")
            if (completed > 0) add("$completed completed")
            if (failed > 0) add("$failed failed")
            if (cancelled > 0) add("$cancelled cancelled")
        }.joinToString(" · ")

    companion object {
        fun of(
            members: List<SubagentStreamStore.SubagentState>,
            expectedTotal: Int?,
            toolRunning: Boolean,
        ): SwarmProgress {
            var queued = 0
            var working = 0
            var suspended = 0
            var completed = 0
            var failed = 0
            var cancelled = 0
            for (member in members) {
                when (member.status) {
                    SubagentStatus.Queued -> queued++
                    SubagentStatus.Working -> working++
                    SubagentStatus.Suspended -> suspended++
                    SubagentStatus.Completed -> completed++
                    SubagentStatus.Failed -> failed++
                    SubagentStatus.Cancelled -> cancelled++
                }
            }
            return SwarmProgress(
                queued, working, suspended, completed, failed, cancelled,
                expectedTotal, toolRunning, sharedModelLine(members),
            )
        }

        private fun sharedModelLine(members: List<SubagentStreamStore.SubagentState>): String? {
            val first = members.firstOrNull() ?: return null
            val model = first.model?.takeIf { it.isNotBlank() } ?: return null
            val effort = first.thinkingEffort?.takeIf { it.isNotBlank() } ?: return null
            val uniform = members.all { it.model == model && it.thinkingEffort == effort }
            return if (uniform) "$model · $effort" else null
        }
    }
}
