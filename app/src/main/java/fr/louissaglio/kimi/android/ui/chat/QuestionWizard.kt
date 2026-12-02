package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.PendingQuestion
import fr.louissaglio.kimi.android.data.chat.QuestionAnswer
import fr.louissaglio.kimi.android.data.chat.ResolvedQuestionParser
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

    /** The session's pending questions, in arrival order: the queue follows them, and
     * the drafts of a question still pending are kept. */
    fun onPending(questions: List<PendingQuestion>) {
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
