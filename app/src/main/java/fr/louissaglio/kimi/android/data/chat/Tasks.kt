package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.parseOrNull
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// docs/server-api.md → Sub-agents → Task frames and controls.

/**
 * Every `task` frame carries the full state and replaces the previous one; the ended
 * frame is the task's last. [detached] is false while a tool call waits on the task.
 * [childAgentId] (`agent-0`) is in another namespace than the `agent-…` task id.
 * [outcome] is set exactly when [status] is [Status.Ended].
 */
data class TaskState(
    val taskId: String,
    val kind: Kind,
    val status: Status,
    val detached: Boolean,
    val description: String = "",
    val outcome: TaskOutcome? = null,
    val phase: String? = null,
    val childAgentId: String? = null,
    val parentToolCallId: String? = null,
    val swarmIndex: Int? = null,
    val command: String? = null,
    val startedAt: Instant? = null,
    val endedAt: Instant? = null,
    val resultSummary: String? = null,
    val error: String? = null,
    val stateReason: String? = null,
    val model: String? = null,
    val thinking: String? = null,
) {
    /** [Other] is work such as a background question, never a job. */
    enum class Kind { Shell, Subagent, Other }

    enum class Status { Running, Ended }

    val isRunning: Boolean get() = status == Status.Running
}

/** [Killed] is a `task.stop`; [Lost] a task the server lost track of. */
enum class TaskOutcome(val wire: String) {
    Completed("completed"),
    Failed("failed"),
    TimedOut("timed_out"),
    Killed("killed"),
    Lost("lost"),
    ;

    companion object {
        fun fromWire(value: String?): TaskOutcome? = entries.firstOrNull { it.wire == value }
    }
}

/** `task.watch` and `task.unwatch` take other parameters: [SessionSocket.watchTask]. */
enum class TaskControl(val wire: String) {
    Stop("task.stop"),
    Background("task.background"),
}

/** Null drops the frame. */
internal fun TaskStateDto.toTaskState(): TaskState? {
    if (taskId.isBlank()) return null
    val status = when (status) {
        "running" -> TaskState.Status.Running
        "ended" -> TaskState.Status.Ended
        else -> return null
    }
    return TaskState(
        taskId = taskId,
        kind = when (kind) {
            "shell" -> TaskState.Kind.Shell
            "subagent" -> TaskState.Kind.Subagent
            else -> TaskState.Kind.Other
        },
        status = status,
        detached = detached,
        description = description.orEmpty(),
        outcome = if (status == TaskState.Status.Ended) TaskOutcome.fromWire(outcome) else null,
        phase = phase.blankToNull(),
        childAgentId = childAgentId.blankToNull(),
        parentToolCallId = parentToolCallId.blankToNull(),
        swarmIndex = swarmIndex,
        command = command.blankToNull(),
        startedAt = startedAt.toInstantOrNull(),
        endedAt = endedAt.toInstantOrNull(),
        resultSummary = resultSummary.blankToNull(),
        error = error.blankToNull(),
        stateReason = stateReason.blankToNull(),
        model = model.blankToNull(),
        thinking = thinking.blankToNull(),
    )
}

private fun String?.blankToNull(): String? = this?.takeIf { it.isNotBlank() }

/** The server sends an ISO-8601 string or epoch millis. */
private fun JsonPrimitive?.toInstantOrNull(): Instant? {
    val primitive = this ?: return null
    if (primitive is JsonNull) return null
    if (!primitive.isString) return primitive.longOrNull?.let(Instant::ofEpochMilli)
    return parseOrNull { Instant.parse(primitive.content) }
}

private val TASK_ID = Regex("""task_id:\s*(\S+)""")

/** A background Bash call's result is a stub whose first line is `task_id: bash-…`, in
 * history too; the output itself lives in the task. */
fun bashTaskIdOf(toolName: String, output: String): String? {
    if (toolName != "Bash") return null
    val id = TASK_ID.find(output.lineSequence().firstOrNull().orEmpty())
        ?.groupValues?.get(1)
    return id?.takeIf { it.startsWith("bash-") }
}

/** A background spawn's result starts with `task_id: agent-…`; a foreground one starts
 * with `agent_id:`. */
fun agentTaskIdOf(toolName: String, output: String): String? {
    if (toolName != AGENT_TOOL_NAME) return null
    val id = TASK_ID.find(output.lineSequence().firstOrNull().orEmpty())
        ?.groupValues?.get(1)
    return id?.takeIf { it.startsWith("agent-") }
}

/** The tool schema's default, not observable on the wire. */
const val DEFAULT_BACKGROUND_BASH_TIMEOUT_SECONDS = 600

/** No task frame carries these: the call's input is their only source. */
data class BashTimeout(
    val seconds: Int?,
    val disabled: Boolean,
) {
    /** Null when the timeout is disabled. */
    val effectiveSeconds: Int?
        get() = seconds ?: if (disabled) null else DEFAULT_BACKGROUND_BASH_TIMEOUT_SECONDS

    val isDefault: Boolean get() = seconds == null && !disabled
}

private val bashArgsJson = Json { ignoreUnknownKeys = true }

private fun bashArgsOf(toolName: String, argsJson: String): JsonObject? {
    if (toolName != "Bash" || argsJson.isBlank()) return null
    return parseOrNull { bashArgsJson.parseToJsonElement(argsJson).jsonObject }
}

fun bashTimeoutOf(args: JsonObject): BashTimeout = BashTimeout(
    seconds = (args["timeout"] as? JsonPrimitive)?.intOrNull,
    disabled = (args["disable_timeout"] as? JsonPrimitive)?.booleanOrNull == true,
)

fun bashTimeoutOf(toolName: String, argsJson: String): BashTimeout? =
    bashArgsOf(toolName, argsJson)?.let(::bashTimeoutOf)

fun bashDescriptionOf(toolName: String, argsJson: String): String? =
    bashArgsOf(toolName, argsJson)?.get("description")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

fun bashCommandOf(toolName: String, argsJson: String): String? =
    bashArgsOf(toolName, argsJson)?.get("command")?.jsonPrimitive?.contentOrNull
