package fr.louissaglio.kimi.android.data.chat

/**
 * A Read call's output is the file extract with `line-number⇥content` prefixes,
 * optionally closed by a `<system>…</system>` status block ("truncated", byte size).
 * Any other shape is left untouched, without a caption.
 */
object ReadOutputs {

    data class Lifted(val content: String, val caption: String?)

    private val STATUS_BLOCK = Regex("""\s*<system>([\s\S]*?)</system>\s*$""")

    fun of(output: String): Lifted {
        val match = STATUS_BLOCK.find(output) ?: return Lifted(output, null)
        val caption = match.groupValues[1].trim()
        if (caption.isEmpty()) return Lifted(output, null)
        return Lifted(output.removeRange(match.range).trimEnd(), caption)
    }
}
