package fr.louissaglio.kimi.android.data.chat

/** Answers route by [questionId], the interaction id; [toolCallId] links the question
 * to its transcript row. [agentId] is the asking agent. */
data class PendingQuestion(
    val questionId: String,
    val toolCallId: String,
    val items: List<Item>,
    val agentId: String = MAIN_AGENT_ID,
) {
    data class Item(
        val id: String,
        val header: String,
        val text: String,
        val options: List<Option>,
        val allowOther: Boolean,
        val multiSelect: Boolean = false,
    )

    data class Option(
        val id: String,
        val label: String,
        val description: String?,
    )
}

sealed interface QuestionAnswer {
    val itemId: String

    data class OptionPick(override val itemId: String, val optionId: String) : QuestionAnswer

    data class Other(override val itemId: String, val text: String) : QuestionAnswer

    /** The server refuses an empty [optionIds]. */
    data class Multi(override val itemId: String, val optionIds: List<String>) : QuestionAnswer

    data class MultiWithOther(
        override val itemId: String,
        val optionIds: List<String>,
        val otherText: String,
    ) : QuestionAnswer
}
