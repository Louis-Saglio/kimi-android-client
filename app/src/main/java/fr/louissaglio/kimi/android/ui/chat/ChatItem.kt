package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.AgentCallDisplay
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ToolMedia
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import java.time.Instant
import kotlinx.serialization.json.JsonObject

enum class ToolStatus { Running, Done, Error }

/** [id] is the LazyColumn key: the item id, or a prompt id for a prompt echo. */
sealed interface ChatItem {
    val id: String

    /** [createdAt] is null on a prompt this client sent until its item arrives.
     * [queued] is the prompt's server-side queue position; null once it leaves it.
     * [steerWaiting] marks a steer this client sent that the server has not inserted
     * yet: it waits for the running step, a tool call included, to end. */
    data class UserMessage(
        override val id: String,
        val text: String,
        val attachments: List<ChatMessage.Part.Attachment> = emptyList(),
        val images: List<ChatMessage.Part.Image> = emptyList(),
        val createdAt: Instant? = null,
        val queued: Int? = null,
        val steerWaiting: Boolean = false,
    ) : ChatItem

    data class AssistantMessage(
        override val id: String,
        val text: String,
        val thinking: String,
    ) : ChatItem

    /** [preview] is blank when the server sent none, [output] while the call runs; the
     * definitive result replaces [output] and [media] wholesale. [input] is the
     * fallback when [args] is null. [subagentId] and [agentTaskId] link an `Agent` call
     * to its child and the child's task; an `AgentSwarm` row has neither: its card
     * navigates by [id]. A row linked to a sub-agent or a job never expands. No frame
     * carries a bash timeout, so the job screen's budget comes from [timeoutSeconds].
     * [liveTail] is the end of the output an executing call has printed so far; empty
     * once it ends. */
    data class ToolActivity(
        override val id: String,
        val name: String,
        val status: ToolStatus,
        val preview: String = "",
        val input: String = "",
        val output: String = "",
        val args: JsonObject? = null,
        val payload: ToolPayload? = null,
        val subagentId: String? = null,
        val bashTaskId: String? = null,
        val agentCall: AgentCallDisplay? = null,
        val agentTaskId: String? = null,
        val resumeHint: String? = null,
        val nextStep: String? = null,
        val timeoutSeconds: Int? = null,
        val timeoutDisabled: Boolean = false,
        val media: List<ToolMedia> = emptyList(),
        val liveTail: List<String> = emptyList(),
    ) : ChatItem

    /** Consecutive tool calls; a non-tool row splits the run. [id] is the first call's
     * id, so the key stays stable while a streaming turn appends to the run. */
    data class ToolGroup(
        override val id: String,
        val tools: List<ToolActivity>,
    ) : ChatItem {
        constructor(tool: ToolActivity) : this(tool.id, listOf(tool))
    }

    /** [summary] is null only while [pending]. The server can leave out any counter. */
    data class CompactionDivider(
        override val id: String,
        val pending: Boolean,
        val tokensBefore: Long? = null,
        val tokensAfter: Long? = null,
        val compactedCount: Int? = null,
        val summary: String? = null,
    ) : ChatItem

    /** A compaction whose model request failed: the context is unchanged, so it is no
     * divider. [message] is the server's, null when it sent none. */
    data class CompactionFailed(
        override val id: String,
        val manual: Boolean,
        val message: String?,
    ) : ChatItem

    /** Closes a turn that stopped early. Only the newest such turn carries one, reset
     * in place; the next turn.started removes it. [continuable]: the footer offers to
     * resume the turn. */
    data class TurnEnd(override val id: String, val label: String, val continuable: Boolean = false) : ChatItem
}

/** The pending divider's: the server runs one compaction per session at a time. */
const val LIVE_COMPACTION_DIVIDER_ID = "compaction_live"

const val TURN_END_ROW_ID = "turn_end"
