package fr.louissaglio.kimi.android.data.chat

/** What fills an agent's context window. [usedTokens] is the server's measured count when
 * it has one, otherwise an estimate: the [groups] need not add up to it. [groups] hold the
 * non-empty roles, largest first. */
data class ContextSummary(
    val usedTokens: Long,
    val groups: List<ContextGroup>,
)

/** [count] is the number of messages, or of tools for [ContextRole.Definition]. */
data class ContextGroup(
    val role: ContextRole,
    val count: Int,
    val tokens: Long,
)

enum class ContextRole(private val wire: String) {
    System("system"),
    Definition("definition"),
    User("user"),
    Reminder("reminder"),
    Assistant("assistant"),
    Tool("tool"),
    Compaction("compaction"),
    ;

    companion object {
        fun fromWire(value: String): ContextRole? = entries.firstOrNull { it.wire == value }
    }
}
