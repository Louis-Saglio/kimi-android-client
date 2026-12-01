package fr.louissaglio.kimi.android.data.chat

/**
 * The server injects harness traffic into user-role messages as XML envelopes
 * (docs/server-api.md, "Internal envelopes in user messages"); the web client hides them.
 * Matching is by the generated shapes, not an XML parse: a `<system-reminder>` the user
 * pasted is stripped too, as on the web client.
 */
object InternalEnvelopes {

    private val TAGS = listOf(
        "system-reminder",
        "notification",
        "local-command-stdout",
        "bash-input",
        "bash-stdout",
        "bash-stderr",
        "kimi-skill-loaded",
        "cron-fire",
    )

    private val ENVELOPE_RES = TAGS.map { tag -> Regex("""<$tag(?:\s[^>]*)?>[\s\S]*?</$tag>""") }

    // The caption the server inlines next to an uploaded image.
    private val IMAGE_CAPTION_RE =
        Regex("""<system>Image compressed to fit model limits:[\s\S]*?</system>""")

    // Server-generated sentences ahead of a <kimi-skill-loaded> block.
    private val SKILL_LEAD_IN_RES = listOf(
        Regex("""User activated the skill "[^"]*"\. Follow the loaded skill instructions\."""),
        Regex("""Skill tool loaded instructions for this request\. Follow them\."""),
    )

    /** Text without envelopes is returned untrimmed. */
    fun strip(text: String): String {
        if (!text.contains('<')) return text
        var result = text
        for (re in ENVELOPE_RES) result = re.replace(result, "")
        result = IMAGE_CAPTION_RE.replace(result, "")
        if (result.length == text.length) return text
        if (text.contains("<kimi-skill-loaded")) {
            for (re in SKILL_LEAD_IN_RES) result = re.replace(result, "")
        }
        return result.trim()
    }
}
