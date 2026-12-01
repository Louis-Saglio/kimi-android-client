package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The client configs (docs/server-api.md → Client configs) are optional cloud policy: a
 * null or disabled config leaves model and effort selection immediate. */
enum class SessionAge(val wire: String) {
    New("new"),
    Old("old"),
}

/** A rule without a valid `session_type` is dropped: the server requires the field and
 * the app does not guess. */
data class SwitchRule(
    val from: List<String>,
    val to: List<String>,
    val sessionType: String,
    val hint: String?,
    val warning: String?,
) {
    fun matches(fromId: String?, toId: String?, age: SessionAge): Boolean =
        fromId != null && toId != null &&
            (sessionType == "all" || sessionType == age.wire) &&
            matchesSide(from, fromId) && matchesSide(to, toId)

    private fun matchesSide(patterns: List<String>, id: String): Boolean =
        patterns.any { it == "*" || it == id }
}

data class SwitchConfirm(
    val enabled: Boolean,
    val rules: List<SwitchRule>,
) {
    fun firstMatch(fromId: String?, toId: String?, age: SessionAge): SwitchRule? =
        if (!enabled) null else rules.firstOrNull { it.matches(fromId, toId, age) }
}

data class EffortSwitchConfig(
    val descriptions: Map<String, String>,
    val confirm: SwitchConfirm,
)

/** [config] is null for an unregistered name or an absent or malformed cloud value: both
 * mean no policy. */
@Serializable
data class ClientConfigData(
    val name: String = "",
    val config: ClientConfigDto? = null,
)

/** Decodes both configs: the model one uses [enable]/[rules], the effort one
 * [descriptions]/[confirm]. */
@Serializable
data class ClientConfigDto(
    val enable: Boolean = false,
    val rules: List<SwitchRuleDto>? = null,
    val descriptions: EffortDescriptionsDto? = null,
    val confirm: SwitchConfirmDto? = null,
)

@Serializable
data class SwitchConfirmDto(
    val enable: Boolean = false,
    val rules: List<SwitchRuleDto>? = null,
)

@Serializable
data class SwitchRuleDto(
    val from: JsonElement? = null,
    val to: JsonElement? = null,
    @SerialName("session_type") val sessionType: String? = null,
    val hint: LocalizedTextDto? = null,
    val warning: LocalizedTextDto? = null,
)

@Serializable
data class LocalizedTextDto(
    val en: String? = null,
)

@Serializable
data class EffortDescriptionsDto(
    val enable: Boolean = false,
    val items: Map<String, LocalizedTextDto> = emptyMap(),
)

internal fun ClientConfigDto.toSwitchConfirm(): SwitchConfirm = SwitchConfirm(
    enabled = enable,
    rules = rules.orEmpty().mapNotNull { it.toDomain() },
)

internal fun ClientConfigDto.toEffortSwitchConfig(): EffortSwitchConfig = EffortSwitchConfig(
    descriptions = descriptions?.takeIf { it.enable }?.items.orEmpty()
        .mapNotNull { (effort, text) -> text.en?.takeIf { it.isNotBlank() }?.let { effort to it } }
        .toMap(),
    confirm = confirm?.let { SwitchConfirm(it.enable, it.rules.orEmpty().mapNotNull { rule -> rule.toDomain() }) }
        ?: SwitchConfirm(enabled = false, rules = emptyList()),
)

internal fun SwitchRuleDto.toDomain(): SwitchRule? {
    val type = sessionType?.lowercase()?.takeIf { it == "old" || it == "new" || it == "all" } ?: return null
    val from = from.toPatternList() ?: return null
    val to = to.toPatternList() ?: return null
    return SwitchRule(
        from = from,
        to = to,
        sessionType = type,
        hint = hint?.en?.takeIf { it.isNotBlank() },
        warning = warning?.en?.takeIf { it.isNotBlank() },
    )
}

private fun JsonElement?.toPatternList(): List<String>? = when (this) {
    is JsonPrimitive -> contentOrNull?.takeIf { it.isNotBlank() }?.let(::listOf)
    is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { value -> value.isNotBlank() } }
        .takeIf { it.isNotEmpty() }
    else -> null
}
