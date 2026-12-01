package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ToolPayload
import javax.inject.Inject
import javax.inject.Singleton

/** Payloads are too large for nav arguments. Process death empties the store; the
 * screen then shows its missing-content state. Main thread only. */
@Singleton
class ToolContentStore @Inject constructor() {

    /** [output] is a snapshot taken at tap time; the Read viewer's content is the output. */
    data class Entry(val payload: ToolPayload, val output: String = "")

    private val contents = mutableMapOf<String, Entry>()

    fun put(toolCallId: String, payload: ToolPayload, output: String = "") {
        contents[toolCallId] = Entry(payload, output)
    }

    fun consume(toolCallId: String): Entry? = contents.remove(toolCallId)
}
