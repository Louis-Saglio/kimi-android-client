package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.PendingQuestion
import fr.louissaglio.kimi.android.data.chat.QuestionAnswer
import fr.louissaglio.kimi.android.data.chat.ResolvedQuestionParser
import fr.louissaglio.kimi.android.data.chat.SessionEvent
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val ChatViewModel.UiState.isQuestionSubmittable: Boolean
    get() = pendingQuestions.firstOrNull()?.items?.all { item ->
        questionOtherTexts[item.id]?.isNotBlank() == true || questionSelections[item.id]?.isNotEmpty() == true
    } == true

internal val ChatViewModel.UiState.isQuestionStepAnswered: Boolean
    get() = pendingQuestions.firstOrNull()?.items?.getOrNull(questionStep)?.let { item ->
        questionOtherTexts[item.id]?.isNotBlank() == true || questionSelections[item.id]?.isNotEmpty() == true
    } == true

/** Holds no state of its own: it updates [ChatViewModel.UiState]. */
internal class QuestionWizard(
    private val scope: () -> CoroutineScope,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    private val state: () -> ChatViewModel.UiState,
    private val updateState: ((ChatViewModel.UiState) -> ChatViewModel.UiState) -> Unit,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
) {

    /** Bumped on every live question event, so [applyColdStart] drops a fetch that a
     * newer event has overtaken. */
    private val seedGuard = SeedGuard()

    /** A resumed subscribe's reset is empty, so a still-pending head only comes back
     * with its re-sent frame a moment later; this keeps its drafts over that gap. */
    private var droppedHeadDrafts: HeadDrafts? = null

    private data class HeadDrafts(
        val questionId: String,
        val selections: Map<String, Set<String>>,
        val otherTexts: Map<String, String>,
        val step: Int,
        val minimized: Boolean,
    )

    fun onOptionPicked(itemId: String, optionId: String) {
        updateState { it.copy(questionSelections = it.questionSelections + (itemId to setOf(optionId))) }
    }

    /** The server does not validate option ids: the client is the only guard. */
    fun onOptionToggled(itemId: String, optionId: String) {
        val item = state().pendingQuestions.firstOrNull()?.items?.firstOrNull { it.id == itemId } ?: return
        if (item.options.none { it.id == optionId }) return
        updateState {
            val current = it.questionSelections[itemId].orEmpty()
            val next = if (optionId in current) current - optionId else current + optionId
            it.copy(
                questionSelections =
                    if (next.isEmpty()) it.questionSelections - itemId
                    else it.questionSelections + (itemId to next),
            )
        }
    }

    fun onOtherTextChange(itemId: String, text: String) {
        updateState { it.copy(questionOtherTexts = it.questionOtherTexts + (itemId to text)) }
    }

    fun onNext() {
        updateState { state ->
            val lastIndex = state.pendingQuestions.firstOrNull()?.items?.lastIndex ?: return@updateState state
            if (!state.isQuestionStepAnswered || state.questionStep >= lastIndex) state
            else state.copy(questionStep = state.questionStep + 1)
        }
    }

    fun onBack() {
        updateState { state ->
            if (state.questionStep > 0) state.copy(questionStep = state.questionStep - 1) else state
        }
    }

    /** Purely local: unlike [onDismiss] nothing is posted. */
    fun onMinimize() {
        updateState { it.copy(questionCardMinimized = true) }
    }

    fun onReopen() {
        updateState { it.copy(questionCardMinimized = false) }
    }

    fun onToggle() {
        updateState { it.copy(questionCardMinimized = !it.questionCardMinimized) }
    }

    /** A row's [toolCallId] differs from its question's id. Rows that do not parse
     * (e.g. background-question plain-text results) do nothing. */
    fun onRowTapped(toolCallId: String, input: String, output: String) {
        val current = state()
        if (toolCallId == current.pendingQuestions.firstOrNull()?.toolCallId) {
            // The read-only view hides the live card: the pending row always surfaces it.
            if (current.resolvedQuestionView != null) {
                updateState {
                    it.copy(resolvedQuestionView = null, resolvedQuestionStep = 0, questionCardMinimized = false)
                }
            } else {
                onToggle()
            }
            return
        }
        if (current.resolvedQuestionView?.toolCallId == toolCallId) {
            onCloseResolvedQuestion()
            return
        }
        val resolved = ResolvedQuestionParser.parse(toolCallId, input, output) ?: return
        updateState { it.copy(resolvedQuestionView = resolved, resolvedQuestionStep = 0) }
    }

    fun onCloseResolvedQuestion() {
        updateState { it.copy(resolvedQuestionView = null, resolvedQuestionStep = 0) }
    }

    fun onResolvedNext() {
        updateState { state ->
            val lastIndex = state.resolvedQuestionView?.items?.lastIndex ?: return@updateState state
            if (state.resolvedQuestionStep >= lastIndex) state
            else state.copy(resolvedQuestionStep = state.resolvedQuestionStep + 1)
        }
    }

    fun onResolvedBack() {
        updateState { state ->
            if (state.resolvedQuestionStep > 0) state.copy(resolvedQuestionStep = state.resolvedQuestionStep - 1)
            else state
        }
    }

    /** The card clears on the server's `ended` frame, for our own answers too, so a
     * failed POST leaves it up. The same holds for [onDismiss]. */
    fun onSubmit() {
        val current = state()
        val question = current.pendingQuestions.firstOrNull() ?: return
        if (!current.isQuestionSubmittable) return
        val answers = question.items.map { item ->
            val otherText = current.questionOtherTexts[item.id]?.takeIf { it.isNotBlank() }?.trim()
            val picks = item.options.map { it.id }.filter { it in current.questionSelections[item.id].orEmpty() }
            when {
                item.multiSelect && otherText != null && picks.isNotEmpty() ->
                    QuestionAnswer.MultiWithOther(item.id, picks, otherText)
                otherText != null -> QuestionAnswer.Other(item.id, otherText)
                item.multiSelect -> QuestionAnswer.Multi(item.id, picks)
                else -> QuestionAnswer.OptionPick(item.id, picks.first())
            }
        }
        scope().launch {
            chatRepository.answerQuestion(
                settingsRepository.current(), sessionId, question.questionId, answers,
            ).onFailure { error -> sendEffect(ChatViewModel.Effect.QuestionFailed(error.toUserMessage())) }
        }
    }

    fun onDismiss() {
        val question = state().pendingQuestions.firstOrNull() ?: return
        scope().launch {
            chatRepository.dismissQuestion(
                settingsRepository.current(), sessionId, question.questionId,
            ).onFailure { error -> sendEffect(ChatViewModel.Effect.QuestionFailed(error.toUserMessage())) }
        }
    }

    /** Deduped in place: the post-ack re-send of a question the reset already queued
     * must neither double it nor move it behind newer ones. */
    fun onRequested(event: SessionEvent.QuestionRequested) {
        seedGuard.bump()
        val question = event.question
        val stash = droppedHeadDrafts?.takeIf { it.questionId == question.questionId }
        if (stash != null) droppedHeadDrafts = null
        updateState {
            val queue = it.pendingQuestions
            val next = it.copy(
                pendingQuestions = if (queue.any { q -> q.questionId == question.questionId }) {
                    queue.map { q -> if (q.questionId == question.questionId) question else q }
                } else {
                    queue + question
                },
            ).prunedQuestionDrafts(it)
            if (stash != null && next.pendingQuestions.firstOrNull()?.questionId == question.questionId) {
                val itemIds = question.items.map { item -> item.id }.toSet()
                next.copy(
                    questionSelections = stash.selections.filterKeys { id -> id in itemIds },
                    questionOtherTexts = stash.otherTexts.filterKeys { id -> id in itemIds },
                    questionStep = stash.step.coerceIn(0, maxOf(question.items.lastIndex, 0)),
                    questionCardMinimized = stash.minimized,
                )
            } else {
                next
            }
        }
    }

    fun onResolved(event: SessionEvent.QuestionResolved) {
        seedGuard.bump()
        if (droppedHeadDrafts?.questionId == event.questionId) droppedHeadDrafts = null
        updateState {
            it.copy(
                pendingQuestions = it.pendingQuestions.filterNot { q -> q.questionId == event.questionId },
            ).prunedQuestionDrafts(it)
        }
    }

    /** Replaces the queue, so a question answered elsewhere while disconnected
     * clears. */
    fun onReset(event: SessionEvent.QuestionsReset) {
        seedGuard.bump()
        val current = state()
        val head = current.pendingQuestions.firstOrNull()
        droppedHeadDrafts = head?.takeIf { h -> event.pending.none { it.questionId == h.questionId } }?.let {
            HeadDrafts(
                questionId = it.questionId,
                selections = current.questionSelections,
                otherTexts = current.questionOtherTexts,
                step = current.questionStep,
                minimized = current.questionCardMinimized,
            )
        }
        updateState {
            it.copy(pendingQuestions = event.pending.distinctBy { q -> q.questionId }).prunedQuestionDrafts(it)
        }
    }

    /** Taken when the cold-start fetch fires. */
    fun captureEvents(): Int = seedGuard.capture()

    fun applyColdStart(questions: List<PendingQuestion>, eventsAtFetch: Int) {
        if (seedGuard.isStale(eventsAtFetch)) return
        updateState { it.copy(pendingQuestions = questions).prunedQuestionDrafts(it) }
    }

    /** A new head always shows expanded and closes the read-only view: live input wins
     * the dock. */
    private fun ChatViewModel.UiState.prunedQuestionDrafts(previous: ChatViewModel.UiState): ChatViewModel.UiState {
        val itemIds = pendingQuestions.flatMap { q -> q.items.map { item -> item.id } }.toSet()
        val head = pendingQuestions.firstOrNull()
        val headChanged =
            head == null || head.questionId != previous.pendingQuestions.firstOrNull()?.questionId
        val step = if (headChanged || questionStep > head.items.lastIndex) 0 else questionStep
        return copy(
            questionSelections = questionSelections.filterKeys { it in itemIds },
            questionOtherTexts = questionOtherTexts.filterKeys { it in itemIds },
            questionStep = step,
            questionCardMinimized = if (headChanged) false else questionCardMinimized,
            resolvedQuestionView = if (headChanged) null else resolvedQuestionView,
            resolvedQuestionStep = if (headChanged) 0 else resolvedQuestionStep,
        )
    }
}
