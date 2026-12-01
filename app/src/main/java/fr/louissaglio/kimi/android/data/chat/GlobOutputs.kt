package fr.louissaglio.kimi.android.data.chat

/**
 * The Glob output is one path per line. [of] strips two tool status lines: the
 * truncation marker heading a capped output (its cap goes to [Lifted.truncatedCount])
 * and the `Found N matches` footer, which the row's header already shows. Other notices
 * stay in the list: they carry information nothing else shows, and their rarity makes
 * the off-by-one header count acceptable. A status-only or blank output parses to null
 * and renders verbatim.
 */
object GlobOutputs {

    /** [truncatedCount] is null when the output carried no clean head marker. */
    data class Lifted(val lines: List<String>, val truncatedCount: Int?)

    private val TRUNCATION_HEADER = Regex(
        """\A\[Truncated at (\d+) matches \n use a more specific pattern\]\nOnly the first \d+ matches are returned\.(?:\n|$)"""
    )
    // End-anchored: a path named "Found N matches" inside the list is not the footer.
    private val FOUND_FOOTER = Regex("""\nFound \d+ matches\s*$""")
    private val NO_MATCHES = Regex("""\ANo matches found\s*$""")
    private val NO_NON_SENSITIVE = Regex("""\ANo non-sensitive matches found \(\d+ sensitive file\(s\) filtered\.\)\s*$""")

    fun of(output: String): Lifted? {
        if (output.isBlank()) return null
        if (NO_MATCHES.containsMatchIn(output) || NO_NON_SENSITIVE.containsMatchIn(output)) return null
        val marker = TRUNCATION_HEADER.find(output)
        val stripped = (marker?.let { output.removeRange(it.range) } ?: output)
            .replace(FOUND_FOOTER, "")
        val lines = stripped.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return null
        return Lifted(lines, marker?.groupValues?.get(1)?.toIntOrNull())
    }
}
