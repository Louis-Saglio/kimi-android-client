package fr.louissaglio.kimi.android.data.chat

/**
 * The exit-code trailer of a failed foreground Bash call is the harness's prose, not
 * wire protocol: a wording change must leave the output verbatim, never crash.
 */
object BashOutputs {

    /** [exitCode] is null when the output carried no clean trailer. */
    data class Lifted(val output: String, val exitCode: Int?)

    private val EXIT_CODE_TRAILER = Regex("""\s*Command failed with exit code: (\d+)\s*$""")

    fun of(output: String): Lifted {
        val match = EXIT_CODE_TRAILER.find(output) ?: return Lifted(output, null)
        val exitCode = match.groupValues[1].toIntOrNull() ?: return Lifted(output, null)
        return Lifted(output.removeRange(match.range).trimEnd(), exitCode)
    }
}
