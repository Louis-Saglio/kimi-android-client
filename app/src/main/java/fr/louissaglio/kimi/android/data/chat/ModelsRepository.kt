package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.network.ApiClient
import fr.louissaglio.kimi.android.data.network.Envelope
import fr.louissaglio.kimi.android.data.network.toAckResult
import fr.louissaglio.kimi.android.data.network.toNullableResult
import fr.louissaglio.kimi.android.data.network.toResult
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Caches live until the server URL changes or [invalidate]; fetch failures are not
 * cached. */
@Singleton
class ModelsRepository @Inject constructor(
    private val api: ApiClient,
) {
    @Volatile
    private var cachedModels: Pair<String, List<ServerModel>>? = null

    @Volatile
    private var cachedConfig: Pair<String, ServerConfig>? = null

    suspend fun models(settings: ServerSettings): Result<List<ServerModel>> {
        val baseUrl = api.baseUrl(settings)
        cachedModels?.let { if (it.first == baseUrl) return Result.success(it.second) }
        val result = fetchModels(settings)
        result.onSuccess { cachedModels = baseUrl to it }
        return result
    }

    suspend fun config(settings: ServerSettings): Result<ServerConfig> {
        val baseUrl = api.baseUrl(settings)
        cachedConfig?.let { if (it.first == baseUrl) return Result.success(it.second) }
        val result = fetchConfig(settings)
        result.onSuccess { cachedConfig = baseUrl to it }
        return result
    }

    /** The server does not fall back to its `default_model` for a session without a
     * model (the turn fails with `model.not_configured`), so prompts carry it. */
    suspend fun defaultModel(settings: ServerSettings): String? =
        config(settings).getOrNull()?.defaultModel

    suspend fun setDefaultModel(settings: ServerSettings, model: String): Result<Unit> {
        val result = api.post(settings, "/api/v1/config", api.jsonBody { put("default_model", model) }) { body ->
            api.json.decodeFromString<Envelope<JsonObject>>(body).toAckResult()
        }
        result.onSuccess { patchCachedConfig(settings) { it.copy(defaultModel = model) } }
        return result
    }

    /** [mode] is the wire value: manual, yolo or auto. */
    suspend fun setDefaultPermissionMode(settings: ServerSettings, mode: String): Result<Unit> {
        val result = api.post(settings, "/api/v1/config", api.jsonBody { put("default_permission_mode", mode) }) { body ->
            api.json.decodeFromString<Envelope<JsonObject>>(body).toAckResult()
        }
        result.onSuccess { patchCachedConfig(settings) { it.copy(defaultPermissionMode = mode) } }
        return result
    }

    suspend fun setDefaultEffort(settings: ServerSettings, effort: String): Result<Unit> {
        val body = api.jsonBody { putJsonObject("thinking") { put("effort", effort) } }
        val result = api.post(settings, "/api/v1/config", body) { responseBody ->
            api.json.decodeFromString<Envelope<JsonObject>>(responseBody).toAckResult()
        }
        result.onSuccess { patchCachedConfig(settings) { it.copy(defaultEffort = effort) } }
        return result
    }

    /** Reads the cache only: the send path must not block on a models fetch. */
    fun cachedSupportEfforts(settings: ServerSettings, model: String?): List<String>? {
        val models = cachedModels?.takeIf { it.first == api.baseUrl(settings) }?.second ?: return null
        return models.firstOrNull { it.model == model }?.supportEfforts
    }

    /** Not cached: the server re-reads the cloud value per request. Null means no
     * confirmation gate. */
    suspend fun modelSwitchConfirm(settings: ServerSettings): Result<SwitchConfirm?> =
        fetchClientConfig(settings, "model_switch_confirm") { it.toSwitchConfirm() }

    /** Not cached, like [modelSwitchConfirm]. Null means no policy. */
    suspend fun effortSwitchConfig(settings: ServerSettings): Result<EffortSwitchConfig?> =
        fetchClientConfig(settings, "effort_switch_confirm") { it.toEffortSwitchConfig() }

    private suspend fun <T> fetchClientConfig(
        settings: ServerSettings,
        name: String,
        map: (ClientConfigDto) -> T,
    ): Result<T?> =
        api.post(settings, "/api/v1/client_configs", api.jsonBody { put("name", name) }) { body ->
            api.json.decodeFromString<Envelope<ClientConfigData>>(body).toNullableResult()
                .map { data -> data?.config?.let(map) }
        }

    private fun patchCachedConfig(settings: ServerSettings, patch: (ServerConfig) -> ServerConfig) {
        val baseUrl = api.baseUrl(settings)
        cachedConfig?.let { if (it.first == baseUrl) cachedConfig = it.first to patch(it.second) }
    }

    /** Called on the `event.config.changed` and `event.model_catalog.changed` frames,
     * whose payloads are not applied. */
    fun invalidate(settings: ServerSettings) {
        val baseUrl = api.baseUrl(settings)
        cachedModels?.let { if (it.first == baseUrl) cachedModels = null }
        cachedConfig?.let { if (it.first == baseUrl) cachedConfig = null }
    }

    private suspend fun fetchModels(settings: ServerSettings): Result<List<ServerModel>> =
        api.get(settings, "/api/v1/models") { body ->
            api.json.decodeFromString<Envelope<ModelListData>>(body).toResult().map { data ->
                data.items.map { it.toDomain() }
            }
        }

    /** The server may answer success without `data`. */
    private suspend fun fetchConfig(settings: ServerSettings): Result<ServerConfig> =
        api.get(settings, "/api/v1/config") { body ->
            api.json.decodeFromString<Envelope<ConfigData>>(body).toNullableResult().map { data ->
                ServerConfig(
                    defaultModel = data?.defaultModel?.takeIf { it.isNotBlank() },
                    defaultEffort = data?.thinking?.effort?.takeIf { it.isNotBlank() },
                    defaultPermissionMode = data?.defaultPermissionMode?.takeIf { it.isNotBlank() },
                    providers = data?.providers.orEmpty().map { (name, dto) ->
                        ServerProvider(
                            name = name,
                            type = dto.type,
                            baseUrl = dto.baseUrl,
                            hasApiKey = dto.hasApiKey,
                        )
                    },
                    modelAliases = data?.models.orEmpty().mapNotNull { (alias, dto) ->
                        dto.model?.takeIf { it.isNotBlank() }?.let { alias to it }
                    }.toMap(),
                )
            }
        }

    private fun ModelDto.toDomain(): ServerModel = ServerModel(
        provider = provider,
        model = model,
        displayName = displayName,
        maxContextSize = maxContextSize,
        supportEfforts = supportEfforts,
        defaultEffort = defaultEffort,
        upgrade = upgrade?.let { dto ->
            ModelUpgrade(
                model = dto.model,
                migrationMarkdown = dto.migrationMarkdown,
                retirementAt = dto.retirementAt?.let { raw ->
                    runCatching { Instant.parse(raw) }.getOrNull()
                        ?: runCatching { LocalDate.parse(raw).atStartOfDay(ZoneOffset.UTC).toInstant() }.getOrNull()
                },
            )
        },
    )
}
