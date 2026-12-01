package fr.louissaglio.kimi.android.data.search

import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.network.ApiClient
import fr.louissaglio.kimi.android.data.network.Envelope
import fr.louissaglio.kimi.android.data.network.toResult
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** docs/server-api.md → Search. A rejected page token answers envelope code 40001: the
 * caller restarts from page one. The server already drops hits of deleted sessions. */
@Singleton
class SearchApi @Inject constructor(
    private val api: ApiClient,
) {
    /** A null [pageToken] fetches the first page; a null [sessionId] searches every
     * session. */
    suspend fun search(
        settings: ServerSettings,
        query: String,
        pageToken: String? = null,
        sessionId: String? = null,
    ): Result<SearchPage> {
        val body = api.jsonBody {
            put("query", query)
            put("page_size", PAGE_SIZE)
            if (pageToken != null) put("page_token", pageToken)
            if (sessionId != null) {
                putJsonObject("container") { put("session_id", sessionId) }
            }
        }
        val result = api.post(settings, "/api/v1/search", body) { responseBody ->
            api.json.decodeFromString<Envelope<SearchData>>(responseBody).toResult().map { it.toDomain() }
        }
        return if (result.exceptionOrNull()?.isGlobalSearchDisabled() == true) {
            Result.failure(DataError.SearchDisabled)
        } else {
            result
        }
    }

    private fun SearchData.toDomain(): SearchPage = SearchPage(
        items = items.map { it.toDomain() },
        hasMore = hasMore,
        pageToken = pageToken,
        // Both mean the results may be incomplete; the screen shows one banner for both.
        indexStale = indexState.stale || indexState.degraded != null,
    )

    private fun SearchHitDto.toDomain(): SearchHit = SearchHit(
        sessionId = sessionId,
        sessionTitle = sessionTitle.takeIf { it.isNotBlank() },
        role = when (role) {
            "user" -> SearchHit.Role.User
            "title" -> SearchHit.Role.Title
            // An unexpected value renders as a reply rather than failing the page.
            else -> SearchHit.Role.Assistant
        },
        snippet = snippet,
        time = runCatching { Instant.ofEpochMilli(time) }.getOrDefault(Instant.EPOCH),
    )

    companion object {
        /** The server accepts 1 to 50. */
        const val PAGE_SIZE = 20
    }
}

/** [pageToken] is opaque, sent back verbatim, and present only when [hasMore]. */
data class SearchPage(
    val items: List<SearchHit>,
    val hasMore: Boolean,
    val pageToken: String?,
    val indexStale: Boolean,
)

data class SearchHit(
    val sessionId: String,
    /** Null when the server's title is blank. */
    val sessionTitle: String?,
    val role: Role,
    val snippet: String,
    val time: Instant,
) {
    enum class Role { User, Assistant, Title }
}

@Serializable
data class SearchData(
    val items: List<SearchHitDto> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("page_token") val pageToken: String? = null,
    @SerialName("index_state") val indexState: IndexStateDto = IndexStateDto(),
    val source: String = "",
)

@Serializable
data class SearchHitDto(
    @SerialName("session_id") val sessionId: String = "",
    @SerialName("workspace_id") val workspaceId: String = "",
    @SerialName("session_title") val sessionTitle: String = "",
    /** "main", a sub-agent id, or "" on title hits. */
    @SerialName("agent_id") val agentId: String = "",
    val role: String = "",
    val snippet: String = "",
    val time: Long = 0,
    /** Absent on title hits. */
    val turn: Int? = null,
    @SerialName("step_id") val stepId: String? = null,
    val score: Double = 0.0,
)

@Serializable
data class IndexStateDto(
    val state: String = "",
    @SerialName("indexed_sessions") val indexedSessions: Int = 0,
    @SerialName("total_sessions") val totalSessions: Int = 0,
    val documents: Int = 0,
    val stale: Boolean = false,
    /** The last background refresh's error, when one failed. */
    val degraded: String? = null,
)

/** With the global index off, the server's default, every search answers 50001 with this
 * message prefix. Any other 50001 stays a plain [DataError.Api]. */
internal fun Throwable.isGlobalSearchDisabled(): Boolean =
    this is DataError.Api &&
        code == GLOBAL_SEARCH_DISABLED_CODE &&
        serverMessage.startsWith(GLOBAL_SEARCH_DISABLED_PREFIX)

private const val GLOBAL_SEARCH_DISABLED_CODE = 50001
private const val GLOBAL_SEARCH_DISABLED_PREFIX = "global search is disabled"
