package fr.louissaglio.kimi.android.data.chat

import java.util.UUID

/**
 * One prompt submission, built once and posted unchanged by every retry. The server
 * answers a repeated [promptId] with the first answer when the route and body are the
 * same, and with 40927 when they differ. [text] and [attachments] are not both empty.
 */
data class PromptRequest(
    val promptId: String,
    val text: String,
    val attachments: List<FileMeta>,
) {
    companion object {
        /** The server takes any non-empty string and uses it as the user message id;
         * this is the shape its web client generates. */
        fun newPromptId(): String = "msg_" + UUID.randomUUID().toString().replace("-", "")
    }
}
