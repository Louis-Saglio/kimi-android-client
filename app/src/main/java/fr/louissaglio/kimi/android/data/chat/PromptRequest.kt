package fr.louissaglio.kimi.android.data.chat

import java.util.UUID

/**
 * One prompt submission, built once and posted unchanged by every retry. The server
 * answers a repeated [promptId] with the first answer when the route and body are the
 * same, and with 40927 when they differ, so a retry must not re-read the session's
 * picks. [permissionMode] binds the session for its remaining turns. [swarmMode] is
 * always sent: an omitted field leaves the session's mode unchanged. [text] and
 * [attachments] are not both empty.
 */
data class PromptRequest(
    val promptId: String,
    val text: String,
    val attachments: List<FileMeta>,
    val model: String?,
    val thinking: String?,
    val permissionMode: String?,
    val swarmMode: Boolean,
) {
    companion object {
        /** The server takes any non-empty string and uses it as the user message id;
         * this is the shape its web client generates. */
        fun newPromptId(): String = "msg_" + UUID.randomUUID().toString().replace("-", "")
    }
}
