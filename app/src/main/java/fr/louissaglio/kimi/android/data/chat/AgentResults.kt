package fr.louissaglio.kimi.android.data.chat

/** `docs/server-api.md → Sub-agents`. Only background stubs carry a `next_step:` line;
 * foreground results, background stubs and killed-task notifications carry
 * `resume_hint:`. */
fun agentResumeHintOf(toolName: String, output: String): String? =
    agentResultField(toolName, output, "resume_hint")

fun agentNextStepOf(toolName: String, output: String): String? =
    agentResultField(toolName, output, "next_step")

/** The server has no resume endpoint: the user sends this call text as a prompt and
 * the agent runs it. Null when the hint carries no recognizable call. */
fun agentResumeCallOf(hint: String): String? = RESUME_CALL.find(hint)?.value

private fun agentResultField(toolName: String, output: String, key: String): String? {
    if (toolName != AGENT_TOOL_NAME) return null
    return output.lineSequence()
        .firstOrNull { it.startsWith("$key: ") }
        ?.substringAfter(": ")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
}

// The prompt is optional so a resume-only call still pre-fills.
private val RESUME_CALL = Regex("""Agent\(resume="[^"]*"(,\s*prompt="[^"]*")?\)""")
