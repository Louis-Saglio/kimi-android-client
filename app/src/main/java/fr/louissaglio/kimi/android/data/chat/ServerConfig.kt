package fr.louissaglio.kimi.android.data.chat

/**
 * Nulls mean the server has no such value. [defaultPermissionMode] is the wire value.
 * [modelAliases] maps a catalog id to its upstream model id (`kimi-code/k3` → `k3`),
 * the id client-config rules match; a missing entry leaves a switch ungated.
 */
data class ServerConfig(
    val defaultModel: String?,
    val defaultEffort: String?,
    val defaultPermissionMode: String?,
    val providers: List<ServerProvider>,
    val modelAliases: Map<String, String> = emptyMap(),
)

/** The server never sends credentials, only [hasApiKey]. */
data class ServerProvider(
    val name: String,
    val type: String,
    val baseUrl: String,
    val hasApiKey: Boolean,
)
