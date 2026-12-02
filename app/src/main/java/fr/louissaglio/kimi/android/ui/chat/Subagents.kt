package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.AGENT_SWARM_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.AGENT_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.AgentRef
import fr.louissaglio.kimi.android.data.chat.AgentState
import fr.louissaglio.kimi.android.data.chat.Conversation
import fr.louissaglio.kimi.android.data.chat.Item
import fr.louissaglio.kimi.android.data.chat.SwarmResultParser
import fr.louissaglio.kimi.android.data.chat.TaskOutcome
import fr.louissaglio.kimi.android.data.chat.TaskState
import fr.louissaglio.kimi.android.data.chat.Turn
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Suspended is a running sub-agent waiting on its provider. Cancelled is a deliberate
 * stop (`killed`) and never counts as a failure. */
enum class SubagentStatus {
    Queued, Working, Suspended, Completed, Failed, Cancelled;

    val isRunning: Boolean get() = this == Queued || this == Working || this == Suspended
}

/** One member of a swarm. A [ghost] never started: it has no agent and no page. */
data class SwarmMember(
    val agentId: String,
    val description: String,
    val status: SubagentStatus,
    val taskId: String?,
    val swarmIndex: Int?,
    val model: String?,
    val thinking: String?,
    /** The suspend cause while suspended, the result's first line once ended. While
     * it works, only a page observing the member's agent knows its latest line. */
    val activityLine: String?,
    val ghost: Boolean = false,
) {
    val stoppable: Boolean get() = !ghost && taskId != null && status.isRunning
}

/** The latest sub-agent task of each child of this agent, by the child's agent id. A
 * child resumed later has a newer task, which wins. */
internal fun AgentState.childTasks(): Map<String, TaskState> = buildMap {
    for (task in tasks.values) {
        if (task.kind != TaskState.Kind.Subagent) continue
        task.childAgentId?.let { put(it, task) }
    }
}

internal fun TaskState.subagentStatus(): SubagentStatus = when (status) {
    TaskState.Status.Running -> if (phase == PHASE_SUSPENDED) SubagentStatus.Suspended else SubagentStatus.Working
    TaskState.Status.Ended -> when (outcome) {
        TaskOutcome.Completed -> SubagentStatus.Completed
        TaskOutcome.Killed -> SubagentStatus.Cancelled
        TaskOutcome.Failed, TaskOutcome.TimedOut, TaskOutcome.Lost, null -> SubagentStatus.Failed
    }
}

/** The status a child's own conversation implies, for a child whose task the main
 * agent's state does not hold (it ended before this client subscribed). */
internal fun Conversation.subagentStatus(): SubagentStatus? {
    val last = turns.lastOrNull() ?: return null
    if (last.running) return SubagentStatus.Working
    return when (last.outcome) {
        Turn.Outcome.Failed -> SubagentStatus.Failed
        Turn.Outcome.Interrupted -> SubagentStatus.Cancelled
        else -> SubagentStatus.Completed
    }
}

/** The last non-blank line of the latest `assistant_message` holding one. */
internal fun Conversation.lastReplyLine(): String? {
    for (turn in turns.asReversed()) {
        for (item in turn.items.asReversed()) {
            if (item !is Item.AssistantMessage) continue
            item.text.lineSequence().lastOrNull { it.isNotBlank() }?.let { return it.trim() }
        }
    }
    return null
}

/** The `Agent` or `AgentSwarm` call that spawned [childAgentId], by its `agent_refs`,
 * else by the task's `parent_tool_call_id`. Null when the main agent's loaded turns do
 * not hold it. */
internal fun Conversation.spawnCallOf(childAgentId: String, task: TaskState?): Item.ToolCall? {
    var found: Item.ToolCall? = null
    for (turn in turns) {
        for (item in turn.items) {
            if (item !is Item.ToolCall || (item.name != AGENT_TOOL_NAME && item.name != AGENT_SWARM_TOOL_NAME)) continue
            if (item.agentRefs.any { it.agentId == childAgentId } || item.itemId == task?.parentToolCallId) found = item
        }
    }
    return found
}

/**
 * The members of `AgentSwarm` calls and their results, derived again only when the
 * call's item instance or the tasks it spawned change: the reducer keeps the instance
 * of every item a frame does not touch. Not thread-safe: one instance serves one flow
 * of states.
 */
internal class SwarmRosters {

    private class Entry(val call: Item.ToolCall, val tasks: List<TaskState>, val members: List<SwarmMember>)

    private var entries = HashMap<String, Entry>()

    private var results = HashMap<String, Pair<Item.ToolCall, SwarmResultParser.SwarmResult?>>()

    /** Every `AgentSwarm` call [agent]'s loaded turns hold, by call id. */
    fun byCall(agent: AgentState): Map<String, List<SwarmMember>> {
        val conversation = agent.conversation ?: return emptyMap()
        val children = agent.childTasks()
        val kept = HashMap<String, Entry>()
        val byCall = buildMap {
            for (turn in conversation.turns) {
                for (item in turn.items) {
                    if (item is Item.ToolCall && item.name == AGENT_SWARM_TOOL_NAME) {
                        put(item.itemId, entry(item, children, kept).members)
                    }
                }
            }
        }
        entries = kept
        results = HashMap(results.filterKeys { it in kept })
        return byCall
    }

    /** [children] are the spawning agent's [childTasks]. */
    fun of(call: Item.ToolCall, children: Map<String, TaskState>): List<SwarmMember> =
        entry(call, children, entries).members

    /** Null while the call runs, or when its output holds no swarm result. */
    fun result(call: Item.ToolCall): SwarmResultParser.SwarmResult? {
        if (call.running) return null
        results[call.itemId]?.let { (seen, result) -> if (seen === call) return result }
        return SwarmResultParser.of(call.output).also { results[call.itemId] = call to it }
    }

    private fun entry(call: Item.ToolCall, children: Map<String, TaskState>, into: MutableMap<String, Entry>): Entry {
        val tasks = children.values.filter { it.parentToolCallId == call.itemId }
        val cached = entries[call.itemId]
        val entry = if (cached != null && cached.call === call && cached.tasks == tasks) {
            cached
        } else {
            Entry(call, tasks, swarmMembers(call, tasks, result(call)))
        }
        into[call.itemId] = entry
        return entry
    }
}

/**
 * A swarm's members, by swarm index: the call's `agent_refs` and the [tasks] it
 * spawned. A member's ended task frame is its truth; until it arrives, the ended
 * call's [result] settles it, which is the only record of a swarm whose task frames
 * this client never saw. Members the result names as never started are listed as
 * ghosts. A member's task id is its agent id.
 */
private fun swarmMembers(
    call: Item.ToolCall,
    tasks: List<TaskState>,
    result: SwarmResultParser.SwarmResult?,
): List<SwarmMember> {
    val byChild = tasks.associateBy { it.childAgentId }
    val refs = call.agentRefs.filter { it.role == AgentRef.Role.Member }.associateBy { it.agentId }
    val ids = LinkedHashSet<String>(refs.keys)
    tasks.forEach { task -> task.childAgentId?.let(ids::add) }
    result?.members?.forEach { member -> if (!member.notStarted) member.agentId?.let(ids::add) }
    val members = ids.map { agentId ->
        val task = byChild[agentId]
        val settled = result?.members?.firstOrNull { it.agentId == agentId }
        val fromTask = task?.subagentStatus()
        val fromResult = settled?.outcome?.toSubagentStatus()
        val status = when {
            fromTask != null && !fromTask.isRunning -> fromTask
            fromResult != null -> fromResult
            fromTask != null -> fromTask
            call.running -> SubagentStatus.Queued
            else -> SubagentStatus.Cancelled
        }
        SwarmMember(
            agentId = agentId,
            description = task?.description?.takeIf { it.isNotBlank() } ?: settled?.item.orEmpty(),
            status = status,
            taskId = task?.taskId ?: refs[agentId]?.taskId ?: agentId,
            swarmIndex = refs[agentId]?.swarmIndex ?: task?.swarmIndex,
            model = task?.model,
            thinking = task?.thinking,
            activityLine = when {
                status == SubagentStatus.Suspended -> task?.stateReason
                status.isRunning -> null
                else -> (task?.resultSummary ?: task?.error ?: settled?.stopReason)
                    ?.lineSequence()?.firstOrNull { it.isNotBlank() }
            },
        )
    }.sortedBy { it.swarmIndex ?: Int.MAX_VALUE }
    val missing = (result?.members?.size ?: 0) - members.size
    if (result == null || missing <= 0) return members
    val ghosts = result.members.withIndex()
        .filter { (_, member) -> member.notStarted }
        .take(missing)
        .map { (index, member) ->
            SwarmMember(
                agentId = "${call.itemId}:ghost:$index",
                description = member.item.orEmpty(),
                status = SubagentStatus.Cancelled,
                taskId = null,
                swarmIndex = null,
                model = null,
                thinking = null,
                activityLine = member.stopReason,
                ghost = true,
            )
        }
    return members + ghosts
}

/** The `description` argument of an `Agent` or `AgentSwarm` call. */
internal fun Item.ToolCall.descriptionArgument(): String? =
    (input?.get("description") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun SwarmResultParser.Outcome.toSubagentStatus(): SubagentStatus = when (this) {
    SwarmResultParser.Outcome.Completed -> SubagentStatus.Completed
    SwarmResultParser.Outcome.Failed -> SubagentStatus.Failed
    SwarmResultParser.Outcome.Aborted -> SubagentStatus.Cancelled
}

/** A running task's `phase` while it waits on its provider (a rate limit). */
private const val PHASE_SUSPENDED = "suspended"
