package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** A tool call's `args` parsed per tool. A call without a payload renders the generic
 * table ([ToolDetailFields]); `GetGoal` and `EnterPlanMode` have none by design. */
sealed interface ToolPayload {

    /** Diffed client-side, old against new: no file fetch, no surrounding context. */
    data class Edit(
        val path: String,
        val oldString: String,
        val newString: String,
        val replaceAll: Boolean,
    ) : ToolPayload

    /** [offset] and [limit] are the wire's `line_offset` and `n_lines`; both null for a
     * full-file read. The file text shown is the call's output. */
    data class Read(
        val path: String,
        val offset: Int?,
        val limit: Int?,
    ) : ToolPayload {

        /** The wire's own numbers, 1-based as sent. */
        val rangeLabel: String?
            get() = when {
                offset != null && limit != null -> "lines $offset–${offset + limit - 1}"
                limit != null -> "lines 1–$limit"
                offset != null -> "lines $offset–end"
                else -> null
            }
    }

    /** [append] is `mode: "append"`; overwrite is the default. */
    data class Write(
        val path: String,
        val content: String,
        val append: Boolean,
    ) : ToolPayload {

        /** A trailing newline's empty tail counts as a line. */
        val lineCount: Int get() = content.lines().size

        /** UTF-8, the wire's encoding. */
        val byteSize: Long get() = content.toByteArray().size.toLong()
    }

    /** [description] and [cwd] are null when blank. The expanded row's chips read the
     * row's own timeout fields, not [timeoutSeconds]/[timeoutDisabled]. */
    data class Bash(
        val command: String,
        val description: String?,
        val cwd: String?,
        val timeoutSeconds: Int?,
        val timeoutDisabled: Boolean,
    ) : ToolPayload

    /** [path] is null when blank. */
    data class Glob(
        val pattern: String,
        val path: String?,
        val includeIgnored: Boolean,
    ) : ToolPayload

    data class WebSearch(val query: String) : ToolPayload

    data class FetchUrl(val url: String) : ToolPayload

    /** [path] and [glob] are null when blank. [outputMode] stays a string so that an
     * unknown value still gets the rich row; only the result parse falls back to verbatim.
     * head_limit, offset and `-n` are left out: they never show. */
    data class Grep(
        val pattern: String,
        val path: String?,
        val glob: String?,
        val outputMode: String,
        val caseInsensitive: Boolean,
        val contextBefore: Int?,
        val contextAfter: Int?,
        val multiline: Boolean,
        val includeIgnored: Boolean,
        val type: String?,
    ) : ToolPayload {

        val contextChips: List<String>
            get() {
                val before = contextBefore ?: 0
                val after = contextAfter ?: 0
                return when {
                    before == after -> if (before > 0) listOf("±$before") else emptyList()
                    else -> buildList {
                        if (after > 0) add("+$after")
                        if (before > 0) add("-$before")
                    }
                }
            }

        val hasNonDefaultKnobs: Boolean
            get() = caseInsensitive || contextChips.isNotEmpty() || multiline || includeIgnored || type != null
    }

    /** The call's result is `key: value` prose, not JSON, so it stays unparsed. */
    data class CronCreate(
        val cron: String,
        val prompt: String,
        val recurring: Boolean,
    ) : ToolPayload

    data class CronDelete(val id: String) : ToolPayload

    data class TaskOutput(val taskId: String) : ToolPayload

    data class TaskStop(val taskId: String) : ToolPayload

    /** [taskId] is null for a wait-any call. */
    data class WaitFor(val taskId: String?) : ToolPayload

    data class TaskList(val activeOnly: Boolean, val limit: Int?) : ToolPayload

    /** [args] is null when blank. */
    data class Skill(val skill: String, val args: String?) : ToolPayload

    /** Both region dimensions are null unless the call gave both. */
    data class ReadMedia(
        val path: String,
        val regionWidth: Int?,
        val regionHeight: Int?,
    ) : ToolPayload {

        val cropLabel: String?
            get() = if (regionWidth != null && regionHeight != null) "crop ${regionWidth}×${regionHeight}" else null
    }

    /** Empty for a plain plan approval. */
    data class ExitPlanMode(val optionLabels: List<String>) : ToolPayload

    /** [completionCriterion] is null when blank. */
    data class CreateGoal(val objective: String, val completionCriterion: String?) : ToolPayload

    /** [status] stays a string so that an unknown value still gets a neutral badge. */
    data class UpdateGoal(val status: String) : ToolPayload {

        enum class BadgeColor { SUCCESS, ERROR, PRIMARY, NEUTRAL }

        val badgeColor: BadgeColor
            get() = when (status) {
                "complete" -> BadgeColor.SUCCESS
                "blocked" -> BadgeColor.ERROR
                "active" -> BadgeColor.PRIMARY
                else -> BadgeColor.NEUTRAL
            }
    }

    /** [value] may be fractional (1.5 hours). */
    data class SetGoalBudget(val value: Double, val unit: String) : ToolPayload

    /** [expectedTotal] lets the swarm card show totals before every member has spawned;
     * null when the call carries neither `items` nor `resume_agent_ids`. */
    data class AgentSwarm(val description: String?, val expectedTotal: Int?) : ToolPayload
}

/** Null for an unknown tool or a call missing a required key. */
object ToolPayloads {

    private const val EDIT_TOOL_NAME = "Edit"
    private const val READ_TOOL_NAME = "Read"
    private const val WRITE_TOOL_NAME = "Write"
    private const val BASH_TOOL_NAME = "Bash"
    private const val GLOB_TOOL_NAME = "Glob"
    private const val WEB_SEARCH_TOOL_NAME = "WebSearch"
    private const val FETCH_URL_TOOL_NAME = "FetchURL"
    private const val GREP_TOOL_NAME = "Grep"
    private const val CRON_CREATE_TOOL_NAME = "CronCreate"
    private const val CRON_DELETE_TOOL_NAME = "CronDelete"
    private const val TASK_OUTPUT_TOOL_NAME = "TaskOutput"
    private const val TASK_STOP_TOOL_NAME = "TaskStop"
    private const val WAIT_FOR_TOOL_NAME = "WaitFor"
    private const val TASK_LIST_TOOL_NAME = "TaskList"
    private const val SKILL_TOOL_NAME = "Skill"
    private const val READ_MEDIA_TOOL_NAME = "ReadMediaFile"
    private const val EXIT_PLAN_MODE_TOOL_NAME = "ExitPlanMode"
    private const val CREATE_GOAL_TOOL_NAME = "CreateGoal"
    private const val UPDATE_GOAL_TOOL_NAME = "UpdateGoal"
    private const val SET_GOAL_BUDGET_TOOL_NAME = "SetGoalBudget"

    fun of(toolName: String, args: JsonObject?): ToolPayload? = when (toolName) {
        EDIT_TOOL_NAME -> editOf(args)
        READ_TOOL_NAME -> readOf(args)
        WRITE_TOOL_NAME -> writeOf(args)
        BASH_TOOL_NAME -> bashOf(args)
        GLOB_TOOL_NAME -> globOf(args)
        WEB_SEARCH_TOOL_NAME -> webSearchOf(args)
        FETCH_URL_TOOL_NAME -> fetchUrlOf(args)
        GREP_TOOL_NAME -> grepOf(args)
        CRON_CREATE_TOOL_NAME -> cronCreateOf(args)
        CRON_DELETE_TOOL_NAME -> cronDeleteOf(args)
        TASK_OUTPUT_TOOL_NAME -> taskOutputOf(args)
        TASK_STOP_TOOL_NAME -> taskStopOf(args)
        WAIT_FOR_TOOL_NAME -> waitForOf(args)
        TASK_LIST_TOOL_NAME -> taskListOf(args)
        SKILL_TOOL_NAME -> skillOf(args)
        READ_MEDIA_TOOL_NAME -> readMediaOf(args)
        EXIT_PLAN_MODE_TOOL_NAME -> exitPlanModeOf(args)
        CREATE_GOAL_TOOL_NAME -> createGoalOf(args)
        UPDATE_GOAL_TOOL_NAME -> updateGoalOf(args)
        SET_GOAL_BUDGET_TOOL_NAME -> setGoalBudgetOf(args)
        AGENT_SWARM_TOOL_NAME -> agentSwarmOf(args)
        else -> null
    }

    private fun editOf(args: JsonObject?): ToolPayload.Edit? {
        if (args == null) return null
        // Empty strings are legitimate: a pure insertion or deletion.
        val path = args.stringOf("path") ?: return null
        val oldString = args.stringOf("old_string") ?: return null
        val newString = args.stringOf("new_string") ?: return null
        return ToolPayload.Edit(path, oldString, newString, args.flagOf("replace_all"))
    }

    private fun readOf(args: JsonObject?): ToolPayload.Read? {
        if (args == null) return null
        val path = args.stringOf("path") ?: return null
        return ToolPayload.Read(path, args.intOf("line_offset"), args.intOf("n_lines"))
    }

    private fun writeOf(args: JsonObject?): ToolPayload.Write? {
        if (args == null) return null
        val path = args.stringOf("path") ?: return null
        // Empty content is legitimate: an empty file.
        val content = args.stringOf("content") ?: return null
        val append = (args["mode"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull == "append"
        return ToolPayload.Write(path, content, append)
    }

    private fun bashOf(args: JsonObject?): ToolPayload.Bash? {
        if (args == null) return null
        val command = args.stringOf("command") ?: return null
        val timeout = bashTimeoutOf(args)
        return ToolPayload.Bash(
            command,
            description = args.stringOf("description")?.takeIf { it.isNotBlank() },
            cwd = args.stringOf("cwd")?.takeIf { it.isNotBlank() },
            timeoutSeconds = timeout.seconds,
            timeoutDisabled = timeout.disabled,
        )
    }

    private fun globOf(args: JsonObject?): ToolPayload.Glob? {
        if (args == null) return null
        val pattern = args.stringOf("pattern") ?: return null
        return ToolPayload.Glob(
            pattern,
            path = args.stringOf("path")?.takeIf { it.isNotBlank() },
            includeIgnored = args.flagOf("include_ignored"),
        )
    }

    private fun grepOf(args: JsonObject?): ToolPayload.Grep? {
        if (args == null) return null
        val pattern = args.stringOf("pattern") ?: return null
        // The tool lets `-C` win over `-A` and `-B`.
        val context = args.intOf("-C")
        return ToolPayload.Grep(
            pattern,
            path = args.stringOf("path")?.takeIf { it.isNotBlank() },
            glob = args.stringOf("glob")?.takeIf { it.isNotBlank() },
            outputMode = args.stringOf("output_mode") ?: GrepResultParser.MODE_FILES_WITH_MATCHES,
            caseInsensitive = args.flagOf("-i"),
            contextBefore = context ?: args.intOf("-B"),
            contextAfter = context ?: args.intOf("-A"),
            multiline = args.flagOf("multiline"),
            includeIgnored = args.flagOf("include_ignored"),
            type = args.stringOf("type")?.takeIf { it.isNotBlank() },
        )
    }

    private fun webSearchOf(args: JsonObject?): ToolPayload.WebSearch? {
        if (args == null) return null
        val query = args.stringOf("query") ?: return null
        return ToolPayload.WebSearch(query)
    }

    private fun fetchUrlOf(args: JsonObject?): ToolPayload.FetchUrl? {
        if (args == null) return null
        val url = args.stringOf("url") ?: return null
        return ToolPayload.FetchUrl(url)
    }

    private fun cronCreateOf(args: JsonObject?): ToolPayload.CronCreate? {
        if (args == null) return null
        val cron = args.stringOf("cron") ?: return null
        val prompt = args.stringOf("prompt") ?: return null
        return ToolPayload.CronCreate(cron, prompt, recurring = args.trueByDefaultFlagOf("recurring"))
    }

    private fun cronDeleteOf(args: JsonObject?): ToolPayload.CronDelete? {
        if (args == null) return null
        val id = args.stringOf("id") ?: return null
        return ToolPayload.CronDelete(id)
    }

    private fun taskOutputOf(args: JsonObject?): ToolPayload.TaskOutput? {
        if (args == null) return null
        val taskId = args.stringOf("task_id") ?: return null
        return ToolPayload.TaskOutput(taskId)
    }

    private fun taskStopOf(args: JsonObject?): ToolPayload.TaskStop? {
        if (args == null) return null
        val taskId = args.stringOf("task_id") ?: return null
        return ToolPayload.TaskStop(taskId)
    }

    private fun waitForOf(args: JsonObject?): ToolPayload.WaitFor? {
        if (args == null) return null
        return ToolPayload.WaitFor(args.stringOf("task_id"))
    }

    private fun taskListOf(args: JsonObject?): ToolPayload.TaskList? {
        if (args == null) return null
        return ToolPayload.TaskList(
            activeOnly = args.trueByDefaultFlagOf("active_only"),
            limit = args.intOf("limit"),
        )
    }

    private fun skillOf(args: JsonObject?): ToolPayload.Skill? {
        if (args == null) return null
        val skill = args.stringOf("skill") ?: return null
        return ToolPayload.Skill(skill, args.stringOf("args")?.takeIf { it.isNotBlank() })
    }

    private fun readMediaOf(args: JsonObject?): ToolPayload.ReadMedia? {
        if (args == null) return null
        val path = args.stringOf("path") ?: return null
        val region = args["region"] as? JsonObject
        val width = region?.intOf("width")
        val height = region?.intOf("height")
        val fullRegion = width != null && height != null
        return ToolPayload.ReadMedia(
            path,
            regionWidth = if (fullRegion) width else null,
            regionHeight = if (fullRegion) height else null,
        )
    }

    private fun exitPlanModeOf(args: JsonObject?): ToolPayload.ExitPlanMode? {
        if (args == null) return null
        val labels = (args["options"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.stringOf("label") }
            ?: emptyList()
        return ToolPayload.ExitPlanMode(labels)
    }

    private fun createGoalOf(args: JsonObject?): ToolPayload.CreateGoal? {
        if (args == null) return null
        val objective = args.stringOf("objective") ?: return null
        return ToolPayload.CreateGoal(objective, args.stringOf("completionCriterion")?.takeIf { it.isNotBlank() })
    }

    private fun updateGoalOf(args: JsonObject?): ToolPayload.UpdateGoal? {
        if (args == null) return null
        val status = args.stringOf("status") ?: return null
        return ToolPayload.UpdateGoal(status)
    }

    private fun setGoalBudgetOf(args: JsonObject?): ToolPayload.SetGoalBudget? {
        if (args == null) return null
        val value = args.doubleOf("value") ?: return null
        val unit = args.stringOf("unit") ?: return null
        return ToolPayload.SetGoalBudget(value, unit)
    }

    private fun agentSwarmOf(args: JsonObject?): ToolPayload.AgentSwarm? {
        if (args == null) return null
        val expectedTotal = (args["items"] as? JsonArray)?.size
            ?: (args["resume_agent_ids"] as? JsonObject)?.size
        val description = args.stringOf("description")?.takeIf { it.isNotBlank() }
        if (expectedTotal == null && description == null) return null
        return ToolPayload.AgentSwarm(description, expectedTotal)
    }

    private fun JsonObject.stringOf(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.intOf(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.doubleOf(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull

    /** A string "true" is not the flag. */
    private fun JsonObject.flagOf(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: false

    private fun JsonObject.trueByDefaultFlagOf(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: true
}
