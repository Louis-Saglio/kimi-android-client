package fr.louissaglio.kimi.android.ui.chat

/** The timeline publishes full text snapshots, while `StreamingMarkdownState` only
 * accepts appends. */
internal class StreamingMarkdownFeed {

    var fed: String = ""
        private set

    sealed interface Action {
        data class Append(val chunk: String) : Action

        data object Reset : Action

        data object None : Action
    }

    fun classify(text: String): Action = when {
        text == fed -> Action.None
        text.startsWith(fed) -> Action.Append(text.substring(fed.length))
        else -> Action.Reset
    }

    /** Call only once the append or seed succeeded. */
    fun markFed(text: String) {
        fed = text
    }
}
