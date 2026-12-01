package fr.louissaglio.kimi.android.data.chat

/**
 * The `AgentSwarm` result text, as `renderSwarmResults` in agent-core-v2 writes it
 * (taken from its source, not a live capture). It is the only persisted per-member
 * record of a settled swarm: ended `task` frames are live-only and `task.list` never
 * re-lists an ended task, so a swarm reopened from history reads its members here.
 *
 * ```
 * <agent_swarm_result>
 * <summary>completed: N, failed: M, aborted: K</summary>   <!-- a count shows only when > 0 -->
 * <resume_hint>...</resume_hint>                           <!-- optional -->
 * <subagent mode="resume" agent_id="agent-3" item="src/a.ts" state="not_started"
 *           outcome="completed|failed|aborted" stop_reason="...">body</subagent>
 * </agent_swarm_result>
 * ```
 *
 * Every attribute but `outcome` is optional. Attribute values are XML-escaped; member
 * bodies are not and may contain `<subagent>` tags of their own, so only depth-0 open
 * tags make members.
 */
object SwarmResultParser {

    data class SwarmResult(
        val completed: Int,
        val failed: Int,
        val aborted: Int,
        val members: List<Member>,
    )

    /** [agentId] is null for a member that never spawned. [notStarted] marks a planned
     * member that was never launched. */
    data class Member(
        val agentId: String?,
        val item: String?,
        val outcome: Outcome,
        val stopReason: String?,
        val notStarted: Boolean,
    )

    enum class Outcome { Completed, Failed, Aborted }

    /** Null when [text] holds no swarm result, as on an error row's plain prose. */
    fun of(text: String): SwarmResult? {
        if (!text.contains(ROOT_OPEN)) return null
        val members = mutableListOf<Member>()
        var rest = text
        while (true) {
            val tagStart = rest.indexOf(MEMBER_OPEN)
            if (tagStart < 0) break
            val tagEnd = rest.indexOf('>', startIndex = tagStart)
            if (tagEnd < 0) break
            val attrs = rest.substring(tagStart + MEMBER_OPEN.length, tagEnd)
            rest.substring(tagEnd + 1).indexOf(MEMBER_CLOSE).let { closeAt ->
                rest = if (closeAt < 0) "" else rest.substring(tagEnd + 1 + closeAt + MEMBER_CLOSE.length)
            }
            when (attribute(attrs, "outcome")) {
                "completed" -> Outcome.Completed
                "failed" -> Outcome.Failed
                "aborted" -> Outcome.Aborted
                else -> continue
            }.let { outcome ->
                members += Member(
                    agentId = attribute(attrs, "agent_id")?.takeIf { it.isNotBlank() },
                    item = attribute(attrs, "item")?.takeIf { it.isNotBlank() },
                    outcome = outcome,
                    stopReason = attribute(attrs, "stop_reason")?.takeIf { it.isNotBlank() },
                    notStarted = attribute(attrs, "state") == "not_started",
                )
            }
        }
        var completed = 0
        var failed = 0
        var aborted = 0
        SUMMARY.find(text)?.let { match ->
            COUNT.findAll(match.groupValues[1]).forEach { count ->
                when (count.groupValues[1]) {
                    "completed" -> completed = count.groupValues[2].toInt()
                    "failed" -> failed = count.groupValues[2].toInt()
                    "aborted" -> aborted = count.groupValues[2].toInt()
                }
            }
        }
        return SwarmResult(completed, failed, aborted, members)
    }

    private const val ROOT_OPEN = "<agent_swarm_result>"
    private const val MEMBER_OPEN = "<subagent"
    private const val MEMBER_CLOSE = "</subagent>"
    private val SUMMARY = Regex("""<summary>(.*?)</summary>""")
    private val COUNT = Regex("""(completed|failed|aborted):\s*(\d+)""")

    /** The leading space in the marker keeps `state` from matching inside a longer name. */
    private fun attribute(attrs: String, name: String): String? {
        val marker = " $name=\""
        val start = attrs.indexOf(marker)
        if (start < 0) return null
        val valueStart = start + marker.length
        val valueEnd = attrs.indexOf('"', startIndex = valueStart)
        if (valueEnd < 0) return null
        return unescape(attrs.substring(valueStart, valueEnd))
    }

    private fun unescape(value: String): String =
        value.replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
}
