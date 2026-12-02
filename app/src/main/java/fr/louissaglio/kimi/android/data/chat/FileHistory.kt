package fr.louissaglio.kimi.android.data.chat

import fr.louissaglio.kimi.android.data.network.ApiClient
import fr.louissaglio.kimi.android.data.network.Envelope
import fr.louissaglio.kimi.android.data.network.toResult
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable

/** docs/server-api.md → Turn file history. A turn is keyed by its [Turn.turnNumber],
 * which differs from its `ordinal` once a system turn precedes it. */
@Singleton
class FileHistoryApi @Inject constructor(
    private val api: ApiClient,
) {
    suspend fun getChanges(settings: ServerSettings, sessionId: String, turnNumber: Int): Result<TurnFileChanges> =
        api.get(settings, "/api/v1/sessions/$sessionId/file-history/changes?turn_number=$turnNumber") { body ->
            api.json.decodeFromString<Envelope<FileChangesData>>(body).toResult().map { data ->
                TurnFileChanges(
                    changes = data.changes.map(::toDomain),
                    recorded = data.recorded,
                )
            }
        }

    /** A null result means the file did not exist at that phase. */
    suspend fun getContent(
        settings: ServerSettings,
        sessionId: String,
        turnNumber: Int,
        path: String,
        phase: FilePhase,
    ): Result<FileContent?> {
        val encoded = URLEncoder.encode(path, StandardCharsets.UTF_8)
        return api.get(
            settings,
            "/api/v1/sessions/$sessionId/file-history/content?turn_number=$turnNumber&path=$encoded&phase=${phase.wire}",
        ) { body ->
            api.json.decodeFromString<Envelope<FileContentData>>(body).toResult().map { data ->
                data.content?.let { dto ->
                    FileContent(version = dto.version, content = dto.content, binary = dto.binary)
                }
            }
        }
    }

    private fun toDomain(dto: FileChangeDto): FileChange = FileChange(
        path = dto.path,
        status = when (dto.status) {
            "added" -> FileChange.Status.Added
            "deleted" -> FileChange.Status.Deleted
            "modified" -> FileChange.Status.Modified
            else -> FileChange.Status.Other
        },
        additions = dto.additions,
        deletions = dto.deletions,
        binary = dto.binary,
        oversize = dto.oversize,
    )
}

/** [recorded] false means the server kept no snapshot for the turn; the list is then
 * empty. */
data class TurnFileChanges(
    val changes: List<FileChange>,
    val recorded: Boolean,
)

/** [binary] and [oversize] files have no comparable content: the before/after viewer
 * never opens for them. */
data class FileChange(
    val path: String,
    val status: Status,
    val additions: Int,
    val deletions: Int,
    val binary: Boolean = false,
    val oversize: Boolean = false,
) {
    /** An unknown wire value reads as [Other] instead of failing the whole page. */
    enum class Status { Added, Modified, Deleted, Other }
}

@Serializable
data class FileChangesData(
    val changes: List<FileChangeDto> = emptyList(),
    val recorded: Boolean = false,
)

@Serializable
data class FileChangeDto(
    val path: String = "",
    val status: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val binary: Boolean = false,
    val oversize: Boolean = false,
)

/** [Start] is the file as the turn found it, [End] as the turn left it. */
enum class FilePhase(val wire: String) { Start("start"), End("end") }

/** [version] is a debugging aid, displayed nowhere. [content] is null when [binary]. */
data class FileContent(
    val version: Int,
    val content: String?,
    val binary: Boolean,
)

@Serializable
data class FileContentData(
    val content: FileContentDto? = null,
)

@Serializable
data class FileContentDto(
    val version: Int = 0,
    val content: String? = null,
    val binary: Boolean = false,
)
