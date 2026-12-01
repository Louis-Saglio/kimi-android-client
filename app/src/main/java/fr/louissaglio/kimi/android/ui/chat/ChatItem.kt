package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.AgentCallDisplay
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ToolMedia
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import java.time.Instant
import kotlinx.serialization.json.JsonObject

enum class ToolStatus { Running, Done, Error }

/** [id] is the LazyColumn key; a streaming bubble uses a synthetic `live_N`. */
sealed interface ChatItem {
    val id: String

    /** [createdAt] is null on live spliced messages until the turn-end refetch.
     * [queued] is the prompt's server-side queue position; null once it leaves it. */
    data class UserMessage(
        override val id: String,
        val text: String,
        val attachments: List<ChatMessage.Part.Attachment> = emptyList(),
        val images: List<ChatMessage.Part.Image> = emptyList(),
        val createdAt: Instant? = null,
        val queued: Int? = null,
    ) : ChatItem

    data class AssistantMessage(
        override val id: String,
        val text: String,
        val thinking: String,
    ) : ChatItem

    /** [preview] is blank when the server sent none, [output] while the call runs; the
     * definitive result replaces [output] and [media] wholesale. [input] is the
     * fallback when [args] is null. An `AgentSwarm` row never has a [subagentId]: its
     * card navigates by [id]. A row linked to a sub-agent or a job never expands.
     * [agentCall] is null on history rows: history parts carry no display. REST never
     * exposes the timeout, so the job screen's budget comes from [timeoutSeconds].
     * Every row path sets the derived fields through [enriched]. */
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
    ) : ChatItem

    /** Consecutive tool calls; a non-tool row splits the run. [id] is the first call's
     * id, so the key stays stable while a streaming turn appends to the run. */
    data class ToolGroup(
        override val id: String,
        val tools: List<ToolActivity>,
    ) : ChatItem {
        constructor(tool: ToolActivity) : this(tool.id, listOf(tool))
    }

    /** Only live rows carry token counts: history does not persist them. [summary] is
     * null only while [pending]. */
    data class CompactionDivider(
        override val id: String,
        val pending: Boolean,
        val tokensBefore: Long? = null,
        val tokensAfter: Long? = null,
        val summary: String? = null,
    ) : ChatItem

    /** Closes a turn that stopped early. Only the newest such turn carries one, reset
     * in place; the next turn.started removes it. */
    data class TurnEnd(override val id: String, val label: String) : ChatItem
}

/** One constant: the server runs one compaction per session at a time, and a new run
 * resets the previous run's row in place. */
const val LIVE_COMPACTION_DIVIDER_ID = "compaction_live"

const val TURN_END_ROW_ID = "turn_end"
