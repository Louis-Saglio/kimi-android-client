package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.AgentCallDisplay
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ToolMedia
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import java.time.Instant
import kotlinx.serialization.json.JsonObject

enum class ToolStatus { Running, Done, Error }

/** One row of the chat timeline. [id] is the LazyColumn key: message id for bubbles,
 * tool call id for activity rows, first tool call id of the run for [ToolGroup],
 * synthetic `live_N` for in-flight streaming bubbles. */
sealed interface ChatItem {
    val id: String

    /** [attachments] are the non-image files from the message origin's structured
     * `attachments` array, [images] the inlined image parts; both empty for plain
     * messages. [createdAt] is the server timestamp, shown as a caption under the
     * bubble; null on live spliced messages until the turn-end refetch.
     * [queued] is the prompt's queue position while it waits server-side: set on the
     * optimistic local echo by a queued `prompt.upsert`, cleared when the prompt leaves
     * the queue (or when the splice heals the echo) — the caption shows "Queued #N"
     * while set. */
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

    /** One row per tool call. [preview] is the one-line summary of the call's input
     * (e.g. the shell command for Bash); blank when the server sent none. [args] is the
     * call's raw arguments object, rendered by the expanded row as a key/value table
     * (ToolDetailFields); [input] is the same input pretty-printed — the expanded row's
     * fallback when no object args exist. [payload] is the args' typed, per-tool parse
     * (ToolPayloads, derived wherever args is set, first-writer-wins like it): a parsed
     * payload switches the row to its rich treatment. An Edit row opens the diff
     * screen and a Read/Write row the file content screen instead of expanding inline.
     * A foreground Bash row expands inline with a terminal-styled detail block. The
     * Glob/WebSearch/FetchURL lookup rows expand inline with the result rendered per
     * tool in place of the generic args table; the Grep row joins them, its result
     * parsed per `output_mode`. A CronCreate row expands to the full scheduled prompt
     * (its `key: value` prose result stays verbatim); CronDelete/CronList stay lean.
     * A TaskOutput/TaskStop/WaitFor payload's task_id links the row to the job screen
     * like [bashTaskId] does.
     * [output] is the result text; either may be blank while the call is still
     * running. The definitive result output replaces it wholesale. [subagentId] links
     * an `Agent` row to its sub-agent's page; null rows are not tappable. It is the
     * single-`Agent` link: an `AgentSwarm` row never carries it — the swarm card
     * navigates by the tool call id the row already holds.
     * [bashTaskId] links a background `Bash` row to its job screen — parsed from the
     * result's `task_id: bash-…` first line; like the sub-agent link, a linked row
     * never expands. [agentCall] is the parsed `agent_call` display of a witnessed
     * `Agent` spawn: it switches the row to the dedicated spawn row ("{name}
     * sub-agent", prompt preview, "Background" badge) — history parts carry no
     * display, so committed rows fall back to the generic treatment.
     * [agentTaskId] links a background spawn's row to its job screen — parsed from the
     * result's `task_id: agent-…` first line like [bashTaskId].
     * [resumeHint]/[nextStep] are the result's `resume_hint:`/`next_step:`
     * continuation blocks (AgentResults), the spawn row's "Next step" section copy;
     * null on hint-less results.
     * [timeoutSeconds]/[timeoutDisabled] are the call input's timeout knobs — the job
     * screen's budget display derives from them (REST never exposes the timeout). The
     * link/budget fields are derived by the ONE enrichment pass every row path routes
     * through ([enriched]).
     * [media] are the result's `session_media` references (a content-part array
     * output): the expanded row renders the images through the chat's session-media
     * thumbnail path and videos as filename chips, the collapsed row a small media
     * indicator. They follow [output]'s merge rules (the definitive result replaces
     * them, history/orphan merges keep the first non-empty). */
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

    /** A run of consecutive tool calls collapsed into one card, like the
     * web client. Built by [ChatTimeline] — the reducer groups in both the committed
     * and the live path, so a non-tool row always splits the run. [id] is the first
     * tool call's id: appending to the group while a turn streams keeps the key stable. */
    data class ToolGroup(
        override val id: String,
        val tools: List<ToolActivity>,
    ) : ChatItem {
        constructor(tool: ToolActivity) : this(tool.id, listOf(tool))
    }

    /** A compaction divider, the timeline trace of a `/compact`: [pending]
     * while the server summarizes ("Compacting context…"), done afterwards. Done rows
     * carry the token delta when the completion event reported it (live); history-sourced
     * rows have none — the numbers are not persisted. [summary] (null only while pending)
     * opens the "Compaction summary" screen on tap. The live row's [id] is
     * the synthetic [LIVE_COMPACTION_DIVIDER_ID]; a history-sourced row keys on the
     * summary message id. */
    data class CompactionDivider(
        override val id: String,
        val pending: Boolean,
        val tokensBefore: Long? = null,
        val tokensAfter: Long? = null,
        val summary: String? = null,
    ) : ChatItem

    /** The turn-end footer: one muted line closing a turn that stopped
     * early, its [label] the `turn.ended.interruptReason` copy ("Cancelled", "Stopped:
     * max steps", …). Only the newest ended turn carries one — a constant id reset in
     * place like [CompactionDivider]; the next turn.started removes it. */
    data class TurnEnd(override val id: String, val label: String) : ChatItem
}

/** LazyColumn key of the live compaction divider: one constant — the
 * server runs one compaction per session at a time, and a new run resets the previous
 * run's done row in place instead of stacking a second key (ChatTimeline). */
const val LIVE_COMPACTION_DIVIDER_ID = "compaction_live"

/** LazyColumn key of the turn-end footer: one constant — only the newest
 * ended turn's footer shows, reset in place on a successive early stop (ChatTimeline). */
const val TURN_END_ROW_ID = "turn_end"
