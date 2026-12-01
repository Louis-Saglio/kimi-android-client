package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The one-line preview of a tool-activity row. Bash and Agent rows lead with the
 * human-written `description`, as the CLI does. */
object ToolPreview {

    private val IDENTIFYING_KEYS = listOf("command", "path")
    private val BASH_IDENTIFYING_KEYS = listOf("description", "command", "path")
    private val AGENT_IDENTIFYING_KEYS = listOf("description")
    private val GLOB_IDENTIFYING_KEYS = listOf("pattern")
    private val WEB_SEARCH_IDENTIFYING_KEYS = listOf("query")
    private val FETCH_URL_IDENTIFYING_KEYS = listOf("url")
    private val GREP_IDENTIFYING_KEYS = listOf("pattern")
    private val CRON_CREATE_IDENTIFYING_KEYS = listOf("cron")
    private val CRON_DELETE_IDENTIFYING_KEYS = listOf("id")
    private val CREATE_GOAL_IDENTIFYING_KEYS = listOf("objective")
    private val WHITESPACE = Regex("\\s+")

    fun of(toolName: String?, input: JsonObject?): String {
        if (input.isNullOrEmpty()) return ""
        when (toolName) {
            "Skill" -> {
                val skill = (input["skill"] as? JsonPrimitive)?.contentOrNull
                if (!skill.isNullOrBlank()) {
                    val skillArgs = (input["args"] as? JsonPrimitive)?.contentOrNull
                    return oneLine(if (skillArgs.isNullOrBlank()) skill else "$skill $skillArgs")
                }
            }
            // The primitive's own content keeps 30 as "30", never "30.0".
            "SetGoalBudget" -> {
                val value = (input["value"] as? JsonPrimitive)?.contentOrNull
                val unit = (input["unit"] as? JsonPrimitive)?.contentOrNull
                if (!value.isNullOrBlank() && !unit.isNullOrBlank()) return oneLine("$value $unit")
            }
        }
        val keys = when (toolName) {
            "Bash" -> BASH_IDENTIFYING_KEYS
            "Agent", "AgentSwarm" -> AGENT_IDENTIFYING_KEYS
            "Glob" -> GLOB_IDENTIFYING_KEYS
            "WebSearch" -> WEB_SEARCH_IDENTIFYING_KEYS
            "FetchURL" -> FETCH_URL_IDENTIFYING_KEYS
            "Grep" -> GREP_IDENTIFYING_KEYS
            "CronCreate" -> CRON_CREATE_IDENTIFYING_KEYS
            "CronDelete" -> CRON_DELETE_IDENTIFYING_KEYS
            "CreateGoal" -> CREATE_GOAL_IDENTIFYING_KEYS
            else -> IDENTIFYING_KEYS
        }
        for (key in keys) {
            val value = (input[key] as? JsonPrimitive)?.contentOrNull
            if (!value.isNullOrBlank()) return oneLine(value)
        }
        return oneLine(input.toString())
    }

    internal fun oneLine(raw: String): String = raw.replace(WHITESPACE, " ").trim()
}
