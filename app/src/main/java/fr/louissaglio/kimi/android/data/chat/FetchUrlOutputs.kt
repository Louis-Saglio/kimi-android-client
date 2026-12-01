package fr.louissaglio.kimi.android.data.chat

/**
 * The FetchURL output opens with a tool-generated preamble: one sentence on what the
 * content is (the extracted main text, or the full body verbatim), a citation
 * instruction for the model, then a blank line. [of] lifts the sentence into
 * [Lifted.note] and drops the instruction; any other shape is left untouched.
 */
object FetchUrlOutputs {

    /** [note] is null when the output has no clean preamble, error outputs included. */
    data class Lifted(val content: String, val note: String?)

    // The sentence is captured loosely so a reworded preamble of the same shape still lifts.
    private val NOTE_HEADER = Regex(
        """\A(The returned content is [^\n]+?\.) If you use it in your answer, cite this page as a markdown link, e\.g\. \[title]\(url\)\.\n\n"""
    )

    fun of(output: String): Lifted {
        val match = NOTE_HEADER.find(output) ?: return Lifted(output, null)
        return Lifted(output.removeRange(match.range), match.groupValues[1])
    }
}
