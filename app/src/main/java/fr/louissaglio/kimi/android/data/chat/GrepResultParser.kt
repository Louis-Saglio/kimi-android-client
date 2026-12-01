package fr.louissaglio.kimi.android.data.chat

/**
 * The Grep output per `output_mode`, in the tool's own prose (docs/server-api.md → Tools):
 *
 * - `content`: `path:NN:text` match lines, `path-NN-text` context lines, `--` between
 *   non-contiguous ranges.
 * - `files_with_matches`: one path per line.
 * - `count_matches`: an optional `Found N total occurrences …` head, then `path:N` lines.
 *
 * [of] strips the tool's notices before parsing, so a truncated result still structures.
 * Any other line outside the mode's grammar turns the whole output to null, rendered
 * verbatim: never a half-parsed mix.
 */
object GrepResultParser {

    const val MODE_CONTENT = "content"
    const val MODE_FILES_WITH_MATCHES = "files_with_matches"
    const val MODE_COUNT_MATCHES = "count_matches"

    /** [notices] are in wire order. */
    sealed interface Result {
        val notices: List<String>

        data class Content(val items: List<ContentItem>, override val notices: List<String>) : Result

        data class FileList(val paths: List<String>, override val notices: List<String>) : Result

        data class Counts(
            val entries: List<CountEntry>,
            val summary: String?,
            override val notices: List<String>,
        ) : Result
    }

    sealed interface ContentItem {

        /** A `--` between two ranges of one file splits them into two groups. */
        data class Group(val path: String, val lines: List<ContentLine>) : ContentItem

        data object Separator : ContentItem
    }

    data class ContentLine(val number: Int, val text: String, val context: Boolean)

    data class CountEntry(val path: String, val count: Int)

    fun of(output: String, mode: String): Result? {
        if (output.isBlank()) return null
        if (NO_MATCHES.containsMatchIn(output)) return null
        val notices = mutableListOf<String>()
        var body = stripTailNotices(output, notices)
        var summary: String? = null
        if (mode == MODE_COUNT_MATCHES) {
            COUNT_SUMMARY.find(body)?.let { match ->
                summary = match.groupValues[1]
                body = body.removeRange(match.range)
            }
            // In count mode the pagination notice sits in the head, after the summary.
            HEAD_PAGINATION_NOTICE.find(body)?.let { match ->
                notices.add(0, match.value.trim())
                body = body.removeRange(match.range)
            }
        }
        if (body.isBlank()) return null
        return when (mode) {
            MODE_CONTENT -> parseContent(body, notices)
            MODE_COUNT_MATCHES -> parseCounts(body, summary, notices)
            MODE_FILES_WITH_MATCHES -> parseFiles(body, notices)
            else -> null
        }
    }

    /** The server's own lazy split: a file name containing `-N-` mis-splits, while matched
     * text containing `:N:` is safe because the real boundary comes first. */
    private val CONTENT_LINE = Regex("""(.*?)([:-])(\d+)\2(.*)""")
    private const val SEPARATOR = "--"
    private val COUNT_LINE = Regex("""(.*):(\d+)""")

    // Anchored so the same prose inside a result body is never stripped: the count
    // summary only at the head, the other notices only at the tail, on a line boundary.
    private val NO_MATCHES = Regex("""\ANo (non-sensitive )?matches found\s*$""")
    private val COUNT_SUMMARY =
        Regex("""\A(Found \d+ total (?:non-sensitive )?occurrences? across \d+ files?\.)(?:\n|$)""")
    private val PAGINATION_NOTICE =
        """Results truncated to \d+ lines \(total: \d+(?: of a partial result set)?\)\. Use offset=\d+ to see more\."""
    private val HEAD_PAGINATION_NOTICE = Regex("""\A(?:$PAGINATION_NOTICE)(?:\n|$)""")
    private val TAIL_NOTICE = Regex(
        """(?:\A|\n)(?:Filtered \d+ sensitive file\(s\): [^\n]*|$PAGINATION_NOTICE""" +
            """|\[Output truncated at \d+ bytes of rg output \n the result set is incomplete\. Narrow the pattern, path, or glob filters and re-run to recover complete results\.\]""" +
            """|Grep timed out after \d+s; partial results returned(?:\. Narrow the path, glob, or pattern and retry for complete results\.)?)$"""
    )

    private fun parseContent(body: String, notices: List<String>): Result? {
        val items = mutableListOf<ContentItem>()
        var groupPath: String? = null
        var groupLines = mutableListOf<ContentLine>()
        fun flushGroup() {
            groupPath?.let { path -> items += ContentItem.Group(path, groupLines.toList()) }
            groupPath = null
            groupLines = mutableListOf()
        }
        for (line in body.lines()) {
            if (line == SEPARATOR) {
                flushGroup()
                items += ContentItem.Separator
                continue
            }
            val match = CONTENT_LINE.matchEntire(line) ?: return null
            val path = match.groupValues[1].takeIf { it.isNotEmpty() } ?: return null
            val number = match.groupValues[3].toIntOrNull() ?: return null
            if (path != groupPath) {
                flushGroup()
                groupPath = path
            }
            groupLines += ContentLine(number, match.groupValues[4], context = match.groupValues[2] == "-")
        }
        flushGroup()
        return Result.Content(items, notices)
    }

    private fun parseCounts(body: String, summary: String?, notices: List<String>): Result? {
        val entries = body.lines().map { line ->
            val match = COUNT_LINE.matchEntire(line) ?: return null
            val path = match.groupValues[1].takeIf { it.isNotEmpty() } ?: return null
            val count = match.groupValues[2].toIntOrNull() ?: return null
            CountEntry(path, count)
        }
        return Result.Counts(entries, summary, notices)
    }

    private fun parseFiles(body: String, notices: List<String>): Result? {
        val paths = body.lines()
        if (paths.any { it.isBlank() }) return null
        return Result.FileList(paths, notices)
    }

    private fun stripTailNotices(output: String, notices: MutableList<String>): String {
        var rest = output
        while (true) {
            val match = TAIL_NOTICE.find(rest) ?: break
            notices.add(0, match.value.trim())
            rest = rest.removeRange(match.range)
        }
        return rest
    }
}
