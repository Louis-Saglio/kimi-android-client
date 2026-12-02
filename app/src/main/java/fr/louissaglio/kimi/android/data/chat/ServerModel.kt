package fr.louissaglio.kimi.android.data.chat

import java.time.Instant

/** [model] is the id sent with prompts. [supportEfforts] and [defaultEffort] are null
 * on models without effort levels. [upgrade] is only shown, never acted on. */
data class ServerModel(
    val provider: String,
    val model: String,
    val displayName: String,
    val maxContextSize: Long,
    val supportEfforts: List<String>? = null,
    val defaultEffort: String? = null,
    val upgrade: ModelUpgrade? = null,
)

/** [model] is the replacement model's alias. */
data class ModelUpgrade(
    val model: String,
    val migrationMarkdown: String,
    val retirementAt: Instant? = null,
)

/** The managed Kimi provider's name in the model catalog: the only provider whose
 * effort descriptions the client config supplies. */
const val MANAGED_KIMI_PROVIDER = "managed:kimi-code"
