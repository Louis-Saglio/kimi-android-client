package fr.louissaglio.kimi.android.data.chat

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** One agent's conversation, oldest turn first (docs/server-api.md → Conversation).
 * [hasMore] is true while older turns exist before the first one held. */
data class Conversation(
    val turns: List<Turn>,
    val hasMore: Boolean,
)

/** [turnId] is never reused, even when an undo lets a later turn take the same
 * [ordinal]. [retry] is set while a failed model request waits to be retried. */
data class Turn(
    val turnId: String,
    val ordinal: Int,
    val running: Boolean,
    val outcome: Outcome? = null,
    val endReason: String? = null,
    val error: TurnError? = null,
    val retry: TurnRetry? = null,
    /** What follows the ended turn: `turn`, `background` or `none`; null when absent. */
    val continuation: String? = null,
    /** The file-history routes key on it. Null on a system turn. */
    val turnNumber: Int? = null,
    val startedAt: Instant? = null,
    val steps: List<TurnStep> = emptyList(),
    val items: List<Item> = emptyList(),
) {
    enum class Outcome { Completed, Interrupted, Failed, Other }

    /** Ended early: cancelled, or failed. */
    val stoppedEarly: Boolean
        get() = !running && (outcome == Outcome.Interrupted || outcome == Outcome.Failed)

    /** The session's `:continue` resumes it, when it is the main agent's latest turn. */
    val continuable: Boolean
        get() = !running && (outcome == Outcome.Interrupted || (outcome == Outcome.Failed && endReason != END_REASON_BLOCKED))

    /** Ended, and the agent opens the next turn at once: the work goes on. */
    val continuesWithNextTurn: Boolean
        get() = !running && continuation == CONTINUATION_TURN
}

private const val CONTINUATION_TURN = "turn"
private const val END_REASON_BLOCKED = "blocked"

data class TurnStep(
    val index: Int,
    val outcome: String? = null,
)

data class TurnRetry(
    val attempt: Int,
    val nextAttempt: Int,
    val maxAttempts: Int,
    val errorMessage: String,
)

data class TurnError(
    val message: String,
    val code: String? = null,
)

/** One item of a turn. [itemId] is stable while the item streams; a tool call's is
 * its tool call id. */
sealed interface Item {
    val itemId: String
    val running: Boolean

    /** Null while running; [Turn.Outcome.Completed] for a finished one. */
    val outcome: Turn.Outcome?

    /** [promptIds] are the ids of the prompts this input carries: a sent prompt's
     * echo ends when one of them is its id. */
    data class UserMessage(
        override val itemId: String,
        override val running: Boolean,
        override val outcome: Turn.Outcome?,
        val promptIds: List<String>,
        val originKind: String?,
        val text: String,
        val attachments: List<ChatMessage.Part.Attachment> = emptyList(),
        val images: List<ChatMessage.Part.Image> = emptyList(),
        val skills: List<SkillActivation> = emptyList(),
        val createdAt: Instant? = null,
    ) : Item

    data class AssistantMessage(
        override val itemId: String,
        override val running: Boolean,
        override val outcome: Turn.Outcome?,
        val text: String,
    ) : Item

    data class Reasoning(
        override val itemId: String,
        override val running: Boolean,
        override val outcome: Turn.Outcome?,
        val text: String,
    ) : Item

    /** [inputText] streams while [stage] is `input`, before [input] parses. [output]
     * is the live output while running (its last 8 KiB) and the result text after; a failed or
     * interrupted call has [error] instead. [taskId] is null on a foreground `Agent`
     * call: its task is in [agentRefs]. */
    data class ToolCall(
        override val itemId: String,
        override val running: Boolean,
        override val outcome: Turn.Outcome?,
        val name: String,
        val stage: String? = null,
        val input: JsonObject? = null,
        val inputText: String = "",
        val output: String = "",
        val error: String? = null,
        val display: ToolDisplay? = null,
        val media: List<ToolMedia> = emptyList(),
        val taskId: String? = null,
        val interactionId: String? = null,
        val startedAt: Instant? = null,
        val agentRefs: List<AgentRef> = emptyList(),
    ) : Item

    /** A `system` item of kind `compaction`. Each counter can be absent. A failed one
     * ([outcome] [Turn.Outcome.Failed]) has no summary and no counter; [error] is its
     * error's message. [manual]: the user asked for it, rather than the server on its own. */
    data class Compaction(
        override val itemId: String,
        override val running: Boolean,
        override val outcome: Turn.Outcome?,
        val summary: String,
        val tokensBefore: Long? = null,
        val tokensAfter: Long? = null,
        val compactedCount: Int? = null,
        val manual: Boolean = true,
        val error: String? = null,
    ) : Item

    /** `notification`, a `system` item of another kind and any type this app does not
     * render. */
    data class Other(
        override val itemId: String,
        override val running: Boolean,
        override val outcome: Turn.Outcome?,
        val type: String,
    ) : Item
}

/** An agent a tool call spawned: the `Agent` call's [Role.Child], or one
 * [Role.Member] of an `AgentSwarm` call. A member's [taskId] is null: its task id is
 * its agent id. */
data class AgentRef(
    val agentId: String,
    val role: Role,
    val swarmIndex: Int? = null,
    val taskId: String? = null,
) {
    enum class Role { Child, Member, Other }
}

/** A skill a prompt activated, with its arguments when it has any. */
data class SkillActivation(val name: String, val args: String? = null)

/** A tool call's `display`. [command] comes with kind `command`, [plan] and [path]
 * with `plan_review`, [agentName], [prompt] and [background] with `agent_call`. */
data class ToolDisplay(
    val kind: String,
    val command: String? = null,
    val agentName: String? = null,
    val prompt: String? = null,
    val background: Boolean = false,
    val plan: String? = null,
    val path: String? = null,
)

/** An `item.updated` frame's `set`: a null field is one the frame does not set. */
data class ItemPatch(
    val running: Boolean? = null,
    val outcome: Turn.Outcome? = null,
    val text: String? = null,
    val promptIds: List<String>? = null,
    val attachments: List<ChatMessage.Part.Attachment>? = null,
    val images: List<ChatMessage.Part.Image>? = null,
    val skills: List<SkillActivation>? = null,
    val stage: String? = null,
    val input: JsonObject? = null,
    val inputText: String? = null,
    val output: String? = null,
    val error: String? = null,
    val display: ToolDisplay? = null,
    val media: List<ToolMedia>? = null,
    val taskId: String? = null,
    val interactionId: String? = null,
    val startedAt: Instant? = null,
    val agentRefs: List<AgentRef>? = null,
)

/** The frames that change a conversation (docs/server-api.md → Conversation → Live
 * conversation frames). */
sealed interface ConversationFrame {
    data class Page(val turns: List<Turn>, val hasMore: Boolean) : ConversationFrame

    /** `turn.started` and `turn.ended`: [turn] carries no items. */
    data class TurnHeader(val turn: Turn) : ConversationFrame

    data class TurnUpdated(val turnId: String, val step: TurnStep?, val retry: TurnRetry?) : ConversationFrame

    /** `item.started` and `item.ended`. */
    data class ItemUpserted(val turnId: String, val item: Item) : ConversationFrame

    data class ItemUpdated(val turnId: String, val itemId: String, val patch: ItemPatch) : ConversationFrame

    data class ItemDelta(val turnId: String, val itemId: String, val field: Field, val delta: String) : ConversationFrame {
        enum class Field { Text, InputText, Output }
    }

    data class ItemRemoved(val turnId: String, val itemId: String) : ConversationFrame

    data class TurnsRemoved(val turnIds: Set<String>) : ConversationFrame
}

/**
 * Applies [frame] to a conversation; null means no `turns` page has arrived yet, and
 * every other frame is dropped until one does (the page holds their effect).
 *
 * A page replaces the conversation from its first turn on and keeps the older turns
 * when that first turn is already held: turn ids are never reused, so this joins the
 * pages loaded before a reconnect. A frame for a turn that is not held is ignored,
 * except a turn header, which is inserted at its ordinal.
 */
fun Conversation?.apply(frame: ConversationFrame): Conversation? = when (frame) {
    is ConversationFrame.Page -> joinPage(frame)
    is ConversationFrame.TurnHeader -> this?.upsertHeader(frame.turn)
    is ConversationFrame.TurnUpdated -> this?.updateTurn(frame.turnId) { turn ->
        turn.copy(
            steps = frame.step?.let { turn.steps.withStep(it) } ?: turn.steps,
            retry = frame.retry,
        )
    }
    is ConversationFrame.ItemUpserted -> this?.updateTurn(frame.turnId) { turn ->
        val index = turn.items.indexOfFirst { it.itemId == frame.item.itemId }
        turn.copy(items = if (index < 0) turn.items + frame.item else turn.items.replaced(index, frame.item))
    }
    is ConversationFrame.ItemUpdated -> this?.updateItem(frame.turnId, frame.itemId) { it.patched(frame.patch) }
    is ConversationFrame.ItemDelta -> this?.updateItem(frame.turnId, frame.itemId) { it.appended(frame.field, frame.delta) }
    is ConversationFrame.ItemRemoved -> this?.updateTurn(frame.turnId) { turn ->
        val items = turn.items.filterNot { it.itemId == frame.itemId }
        if (items.size == turn.items.size) turn else turn.copy(items = items)
    }
    is ConversationFrame.TurnsRemoved -> this?.let { conversation ->
        val turns = conversation.turns.filterNot { it.turnId in frame.turnIds }
        if (turns.size == conversation.turns.size) conversation else conversation.copy(turns = turns)
    }
}

/** Puts [page], the turns before the first one held, ahead of them; its `hasMore`
 * replaces this one's. A turn already held is not added twice. */
fun Conversation.withOlder(page: Conversation): Conversation {
    val held = turns.mapTo(HashSet()) { it.turnId }
    return Conversation(page.turns.filterNot { it.turnId in held } + turns, page.hasMore)
}

private fun Conversation?.joinPage(page: ConversationFrame.Page): Conversation {
    val first = page.turns.firstOrNull()
    val held = if (this == null || first == null) -1 else turns.indexOfFirst { it.turnId == first.turnId }
    return if (this == null || held < 0) {
        Conversation(page.turns, page.hasMore)
    } else {
        Conversation(turns.subList(0, held) + page.turns, hasMore)
    }
}

private fun Conversation.upsertHeader(header: Turn): Conversation {
    val index = turns.indexOfFirst { it.turnId == header.turnId }
    if (index >= 0) return copy(turns = turns.replaced(index, header.copy(items = turns[index].items)))
    val after = turns.indexOfFirst { it.ordinal > header.ordinal }
    val inserted = header.copy(items = emptyList())
    return copy(turns = if (after < 0) turns + inserted else turns.subList(0, after) + inserted + turns.subList(after, turns.size))
}

private inline fun Conversation.updateTurn(turnId: String, update: (Turn) -> Turn): Conversation {
    val index = turns.indexOfLast { it.turnId == turnId }
    if (index < 0) return this
    val turn = turns[index]
    val updated = update(turn)
    return if (updated === turn) this else copy(turns = turns.replaced(index, updated))
}

private inline fun Conversation.updateItem(turnId: String, itemId: String, update: (Item) -> Item): Conversation =
    updateTurn(turnId) { turn ->
        val index = turn.items.indexOfFirst { it.itemId == itemId }
        if (index < 0) return@updateTurn turn
        val item = turn.items[index]
        val updated = update(item)
        if (updated === item) turn else turn.copy(items = turn.items.replaced(index, updated))
    }

private fun List<TurnStep>.withStep(step: TurnStep): List<TurnStep> {
    val index = indexOfFirst { it.index == step.index }
    if (index >= 0) return replaced(index, step)
    val after = indexOfFirst { it.index > step.index }
    return if (after < 0) this + step else subList(0, after) + step + subList(after, size)
}

private fun <T> List<T>.replaced(index: Int, value: T): List<T> = toMutableList().also { it[index] = value }

private fun Item.patched(patch: ItemPatch): Item {
    val running = patch.running ?: running
    val outcome = patch.outcome ?: outcome
    return when (this) {
        is Item.UserMessage -> copy(
            running = running,
            outcome = outcome,
            text = patch.text?.let(InternalEnvelopes::strip) ?: text,
            promptIds = patch.promptIds ?: promptIds,
            attachments = patch.attachments ?: attachments,
            images = patch.images ?: images,
            skills = patch.skills ?: skills,
        )
        is Item.AssistantMessage -> copy(running = running, outcome = outcome, text = patch.text ?: text)
        is Item.Reasoning -> copy(running = running, outcome = outcome, text = patch.text ?: text)
        is Item.ToolCall -> copy(
            running = running,
            outcome = outcome,
            stage = patch.stage ?: stage,
            input = patch.input ?: input,
            inputText = patch.inputText ?: inputText,
            output = patch.output ?: output,
            error = patch.error ?: error,
            display = patch.display ?: display,
            media = patch.media ?: media,
            taskId = patch.taskId ?: taskId,
            interactionId = patch.interactionId ?: interactionId,
            startedAt = patch.startedAt ?: startedAt,
            agentRefs = patch.agentRefs ?: agentRefs,
        )
        is Item.Compaction -> copy(running = running, outcome = outcome)
        is Item.Other -> copy(running = running, outcome = outcome)
    }
}

/** Only a text field takes a delta; any other pairing leaves the item as it is. */
private fun Item.appended(field: ConversationFrame.ItemDelta.Field, delta: String): Item = when {
    field == ConversationFrame.ItemDelta.Field.Text && this is Item.AssistantMessage -> copy(text = text + delta)
    field == ConversationFrame.ItemDelta.Field.Text && this is Item.Reasoning -> copy(text = text + delta)
    field == ConversationFrame.ItemDelta.Field.InputText && this is Item.ToolCall -> copy(inputText = inputText + delta)
    field == ConversationFrame.ItemDelta.Field.Output && this is Item.ToolCall -> copy(output = (output + delta).liveTail())
    else -> this
}

/** A running call can print without end; only the end of its live output is kept, and
 * `item.ended` replaces it with the whole result. */
private const val LIVE_OUTPUT_LIMIT = 8 * 1024

private fun String.liveTail(): String {
    if (length <= LIVE_OUTPUT_LIMIT) return this
    val start = length - LIVE_OUTPUT_LIMIT
    return substring(if (this[start].isLowSurrogate()) start + 1 else start)
}
