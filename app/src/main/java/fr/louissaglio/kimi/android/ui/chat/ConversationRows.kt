package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.AGENT_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.AgentCallDisplay
import fr.louissaglio.kimi.android.data.chat.AgentRef
import fr.louissaglio.kimi.android.data.chat.Conversation
import fr.louissaglio.kimi.android.data.chat.Item
import fr.louissaglio.kimi.android.data.chat.TODO_LIST_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.TaskState
import fr.louissaglio.kimi.android.data.chat.ToolDisplay
import fr.louissaglio.kimi.android.data.chat.ToolPayloads
import fr.louissaglio.kimi.android.data.chat.ToolPreview
import fr.louissaglio.kimi.android.data.chat.Turn
import fr.louissaglio.kimi.android.data.chat.agentNextStepOf
import fr.louissaglio.kimi.android.data.chat.agentResumeHintOf
import fr.louissaglio.kimi.android.data.chat.bashTaskIdOf
import fr.louissaglio.kimi.android.data.chat.bashTimeoutOf
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The chat rows of a conversation. Row keys are item ids, stable while an item
 * streams. A reasoning item shares the row of the reply that follows it, under the
 * reasoning's id. Consecutive tool calls of a turn share one group; `TodoList` calls,
 * notifications and system items other than a compaction render no row.
 *
 * Not thread-safe: one instance serves one flow of conversations. A tool call whose
 * item did not change since the previous call reuses its row instead of being
 * enriched again: the reducer keeps the instance of every item a frame does not touch.
 *
 * [offersContinue] is true for the main agent's conversation only: the session's
 * `:continue` resumes no other agent's turn.
 */
class ConversationRows(private val offersContinue: Boolean = false) {

    private var toolRows = HashMap<String, CachedTool>()

    private class CachedTool(
        val item: Item.ToolCall,
        val turnRunning: Boolean,
        val spawnTask: TaskState?,
        val row: ChatItem.ToolActivity,
    )

    /** [tasks] are the conversation's agent's own tasks: an `Agent` call without
     * `agent_refs` yet finds its child through the task it spawned. */
    fun rows(conversation: Conversation, tasks: Collection<TaskState> = emptyList()): List<ChatItem> {
        val spawnTasks = tasks.filter { it.kind == TaskState.Kind.Subagent && it.parentToolCallId != null }
            .associateBy { it.parentToolCallId }
        val rows = ArrayList<ChatItem>()
        val reused = HashMap<String, CachedTool>()
        for (turn in conversation.turns) {
            var thinkingId: String? = null
            val thinking = StringBuilder()
            var group: MutableList<ChatItem.ToolActivity>? = null
            fun closeGroup() {
                group?.let { tools -> rows += ChatItem.ToolGroup(tools.first().id, tools.toList()) }
                group = null
            }
            fun flushThinking() {
                val id = thinkingId ?: return
                rows += ChatItem.AssistantMessage(id, text = "", thinking = thinking.toString())
                thinkingId = null
                thinking.clear()
            }
            for (item in turn.items) {
                when (item) {
                    is Item.UserMessage -> {
                        closeGroup()
                        flushThinking()
                        val text = item.displayText()
                        if (text.isNotBlank() || item.attachments.isNotEmpty() || item.images.isNotEmpty()) {
                            rows += ChatItem.UserMessage(item.itemId, text, item.attachments, item.images, item.createdAt)
                        }
                    }
                    is Item.Reasoning -> if (item.text.isNotBlank()) {
                        closeGroup()
                        if (thinkingId == null) thinkingId = item.itemId else thinking.append('\n')
                        thinking.append(item.text)
                    }
                    is Item.AssistantMessage -> if (item.text.isNotBlank() || thinkingId != null) {
                        closeGroup()
                        rows += ChatItem.AssistantMessage(thinkingId ?: item.itemId, item.text, thinking.toString())
                        thinkingId = null
                        thinking.clear()
                    }
                    is Item.ToolCall -> if (item.name != TODO_LIST_TOOL_NAME) {
                        flushThinking()
                        val cached = toolRows[item.itemId]
                        val spawnTask = spawnTasks[item.itemId]
                        val row = if (
                            cached != null && cached.item === item && cached.turnRunning == turn.running &&
                            cached.spawnTask == spawnTask
                        ) {
                            cached.row
                        } else {
                            toolRow(item, turn.running, spawnTask)
                        }
                        reused[item.itemId] = CachedTool(item, turn.running, spawnTask, row)
                        (group ?: mutableListOf<ChatItem.ToolActivity>().also { group = it }).add(row)
                    }
                    is Item.Compaction -> {
                        closeGroup()
                        flushThinking()
                        rows += if (item.outcome == Turn.Outcome.Failed) {
                            ChatItem.CompactionFailed(item.itemId, item.manual, item.error?.takeIf { it.isNotBlank() })
                        } else {
                            ChatItem.CompactionDivider(
                                id = item.itemId,
                                pending = false,
                                tokensBefore = item.tokensBefore,
                                tokensAfter = item.tokensAfter,
                                compactedCount = item.compactedCount,
                                summary = item.summary,
                            )
                        }
                    }
                    is Item.Other -> Unit
                }
            }
            closeGroup()
            flushThinking()
        }
        conversation.turns.lastOrNull()?.takeIf { it.stoppedEarly }?.let { last ->
            turnEndCopy(last.endReason, last.error?.message)?.let { label ->
                rows += ChatItem.TurnEnd(TURN_END_ROW_ID, label, continuable = offersContinue && last.continuable)
            }
        }
        toolRows = reused
        return rows
    }

    /** A call still running in an ended turn was cut off with it. */
    private fun toolRow(item: Item.ToolCall, turnRunning: Boolean, spawnTask: TaskState?): ChatItem.ToolActivity {
        val args = item.input ?: item.inputText.takeIf { it.isNotBlank() }?.let(::parseObject)
        val child = item.agentRefs.firstOrNull { it.role == AgentRef.Role.Child }
        val status = when {
            item.running && turnRunning -> ToolStatus.Running
            item.running || item.outcome != Turn.Outcome.Completed -> ToolStatus.Error
            else -> ToolStatus.Done
        }
        return ChatItem.ToolActivity(
            id = item.itemId,
            name = item.name,
            status = status,
            preview = preview(item.name, args, item.display),
            input = args?.let { prettyJson.encodeToString(JsonElement.serializer(), it) }.orEmpty(),
            output = item.error?.takeIf { item.output.isBlank() } ?: item.output,
            args = args,
            payload = ToolPayloads.of(item.name, args),
            agentCall = item.display?.agentCall(),
            media = item.media,
            liveTail = if (status == ToolStatus.Running && item.stage == EXECUTING_STAGE) liveTail(item.output) else emptyList(),
            subagentId = if (item.name == AGENT_TOOL_NAME) child?.agentId ?: spawnTask?.childAgentId else null,
            agentTaskId = if (item.name == AGENT_TOOL_NAME) child?.taskId ?: item.taskId ?: spawnTask?.taskId else null,
        ).enriched()
    }

    /** A partial argument stream renders no arguments rather than a fragment. */
    private fun parseObject(text: String): JsonObject? =
        try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        }

    private fun liveTail(output: String): List<String> =
        output.trimEnd().lines().takeLast(LIVE_TAIL_LINES).takeIf { lines -> lines.any { it.isNotBlank() } }.orEmpty()

    private companion object {
        val prettyJson = Json { prettyPrint = true }
        const val EXECUTING_STAGE = "executing"
        const val LIVE_TAIL_LINES = 4
    }
}

/** The server strips an activated skill's instructions from the text, so the skills
 * show as the command that activates them, as the web client shows them:
 * `/skill:<name>`, its arguments when the text does not already hold them. */
private fun Item.UserMessage.displayText(): String {
    if (skills.isEmpty()) return text
    val commands = skills.joinToString(" ") { skill ->
        val args = skill.args?.takeIf { it !in text }
        if (args == null) "/skill:${skill.name}" else "/skill:${skill.name} $args"
    }
    return if (text.isBlank()) commands else "$commands $text"
}

/** A Bash call's own `description` wins, then the server's display command, else a
 * preview derived from the arguments. */
private fun preview(name: String, args: JsonObject?, display: ToolDisplay?): String {
    if (name == "Bash") {
        val description = (args?.get("description") as? JsonPrimitive)?.contentOrNull
        if (!description.isNullOrBlank()) return ToolPreview.of(name, args)
    }
    return display?.command?.takeIf { it.isNotBlank() } ?: ToolPreview.of(name, args)
}

/** Null for any display but an `agent_call` naming its agent. */
private fun ToolDisplay.agentCall(): AgentCallDisplay? {
    if (kind != "agent_call") return null
    val name = agentName?.takeIf { it.isNotBlank() } ?: return null
    return AgentCallDisplay(name, prompt.orEmpty(), background)
}

/** Every [ChatItem.ToolActivity] field derived from the call's name, input and result
 * text: the background bash task, the continuation hints and the bash timeout. */
private fun ChatItem.ToolActivity.enriched(): ChatItem.ToolActivity {
    val timeout = bashTimeoutOf(name, input)
    return copy(
        bashTaskId = bashTaskId ?: bashTaskIdOf(name, output),
        resumeHint = resumeHint ?: agentResumeHintOf(name, output),
        nextStep = nextStep ?: agentNextStepOf(name, output),
        timeoutSeconds = timeoutSeconds ?: timeout?.seconds,
        timeoutDisabled = timeoutDisabled || (timeout?.disabled == true),
    )
}

/** The footer of a turn that stopped early, by its `end_reason`. Null, an absent or
 * unknown reason, shows no footer. */
internal fun turnEndCopy(endReason: String?, errorMessage: String? = null): String? = when (endReason) {
    "user_cancelled" -> "Cancelled"
    "aborted" -> "Aborted"
    "max_steps" -> "Stopped: max steps"
    "error" -> errorMessage?.takeIf { it.isNotBlank() }?.let { "Stopped: error — $it" } ?: "Stopped: error"
    "filtered" -> "Stopped: filtered"
    "blocked" -> "Stopped: blocked"
    else -> null
}
