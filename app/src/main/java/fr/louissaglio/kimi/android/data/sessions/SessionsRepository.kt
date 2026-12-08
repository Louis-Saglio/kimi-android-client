package fr.louissaglio.kimi.android.data.sessions

import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.network.ApiClient
import fr.louissaglio.kimi.android.data.network.Envelope
import fr.louissaglio.kimi.android.data.network.toResult
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Every call fails with a [Result.failure] of [fr.louissaglio.kimi.android.data.DataError]
 * and never throws. Settings are passed per call so edits apply at once. */
@Singleton
class SessionsRepository @Inject constructor(
    private val api: ApiClient,
    private val json: Json,
) {

    /** [beforeId] null fetches the first page; [pageSize] null uses the server's default (20). */
    suspend fun listSessions(
        settings: ServerSettings,
        beforeId: String? = null,
        workspaceId: String? = null,
        pageSize: Int? = null,
    ): Result<SessionPage> {
        val params = listOfNotNull(
            workspaceId?.let { "workspace_id=$it" },
            pageSize?.let { "page_size=$it" },
            beforeId?.let { "before_id=$it" },
        )
        val query = if (params.isEmpty()) "" else "?" + params.joinToString("&")
        return api.get(settings, "/api/v1/sessions$query") { body ->
            json.decodeFromString<Envelope<SessionListData>>(body).toResult().map { data ->
                SessionPage(
                    items = data.items.map { it.toDomain() },
                    hasMore = data.hasMore,
                )
            }
        }
    }

    /** Hides prompt-less sessions like the web client. Sorted by `updated_at`, which
     * archiving does not bump. */
    suspend fun listArchivedSessions(
        settings: ServerSettings,
        beforeId: String? = null,
        pageSize: Int? = null,
    ): Result<ArchivedSessionPage> {
        val params = listOfNotNull(
            "archived_only=true",
            "exclude_empty=true",
            pageSize?.let { "page_size=$it" },
            beforeId?.let { "before_id=$it" },
        )
        return api.get(settings, "/api/v1/sessions?${params.joinToString("&")}") { body ->
            json.decodeFromString<Envelope<SessionListData>>(body).toResult().map { data ->
                ArchivedSessionPage(
                    items = data.items.map { it.toArchivedDomain() },
                    hasMore = data.hasMore,
                )
            }
        }
    }

    /** One request only: groups past the server's first page stay unshown. Each group holds
     * its workspace's 5 newest sessions. */
    suspend fun listSessionGroups(settings: ServerSettings): Result<List<SessionGroup>> =
        api.get(settings, "/api/v1/sessions?view=by_workspace&group_page_size=5") { body ->
            json.decodeFromString<Envelope<SessionGroupListData>>(body).toResult().map { data ->
                data.groups.map { it.toDomain() }
            }
        }

    suspend fun getSession(settings: ServerSettings, sessionId: String): Result<Session> =
        api.get(settings, "/api/v1/sessions/$sessionId") { body ->
            json.decodeFromString<Envelope<SessionDto>>(body).toResult().map { it.toDomain() }
        }

    /** Null when the session is archived or deleted (40401). */
    suspend fun findUnarchivedSession(settings: ServerSettings, sessionId: String): Result<Session?> =
        api.get(settings, "/api/v1/sessions/$sessionId") { body ->
            json.decodeFromString<Envelope<SessionDto>>(body).toResult()
                .map { dto -> dto.takeUnless { it.archived }?.toDomain() }
        }.recoverCatching { error ->
            if (error is DataError.Api && error.code == SESSION_NOT_FOUND_CODE) null else throw error
        }

    /** Fails (40409) when [workspaceRoot] does not exist on the server. A null [title] gets
     * the server's default. A [worktreeSourceBranch] gives the session a worktree made
     * from that branch: the server answers at once, with the setup running and the
     * project root as the session's directory, and refuses an unknown branch (40001). */
    suspend fun createSession(
        settings: ServerSettings,
        workspaceRoot: String,
        title: String?,
        worktreeSourceBranch: String? = null,
    ): Result<Session> {
        val body = api.jsonBody {
            put("workspace_root", workspaceRoot)
            if (title != null) put("title", title)
            if (worktreeSourceBranch != null) {
                putJsonObject("worktree") { put("source_branch", worktreeSourceBranch) }
            }
        }
        return api.post(settings, "/api/v1/sessions", body) { responseBody ->
            json.decodeFromString<Envelope<SessionDto>>(responseBody).toResult().map { it.toDomain() }
        }
    }

    /** The server names the fork itself, so the body is empty. Refused (40901) while a
     * turn runs on the source. */
    suspend fun forkSession(settings: ServerSettings, sessionId: String): Result<Session> =
        api.post(settings, "/api/v1/sessions/$sessionId:fork", api.jsonBody {}) { responseBody ->
            json.decodeFromString<Envelope<SessionDto>>(responseBody).toResult().map { it.toDomain() }
        }

    /** Answers the session as the action left it; a setup the action started or stopped
     * goes on reporting through the session frames. */
    suspend fun actOnWorktree(
        settings: ServerSettings,
        sessionId: String,
        action: SessionWorktree.Action,
    ): Result<Session> =
        // The route refuses a request with a JSON content type and no body.
        api.post(settings, "/api/v1/sessions/$sessionId/worktree:${action.wire}", api.jsonBody {}) { responseBody ->
            json.decodeFromString<Envelope<SessionDto>>(responseBody).toResult().map { it.toDomain() }
        }

    /** Allowed on a running session. Does not bump `updated_at`, so an undo reinserts the
     * row at its old position. */
    suspend fun archiveSession(settings: ServerSettings, sessionId: String): Result<Boolean> =
        api.post(settings, "/api/v1/sessions/$sessionId:archive", api.jsonBody {}) { responseBody ->
            json.decodeFromString<Envelope<SessionArchiveData>>(responseBody).toResult().map { it.archived }
        }

    /** Pushes no WebSocket event: the caller reinserts the row itself. */
    suspend fun restoreSession(settings: ServerSettings, sessionId: String): Result<Session> =
        api.post(settings, "/api/v1/sessions/$sessionId:restore", api.jsonBody {}) { responseBody ->
            json.decodeFromString<Envelope<SessionDto>>(responseBody).toResult().map { it.toDomain() }
        }

    /** Final. Can be slow: the server drains a running session's background work first.
     * An unknown id answers 40401. Without [worktree] the server leaves a worktree on
     * disk. Answers what it did with the worktree, null when it touched none. */
    suspend fun deleteSession(
        settings: ServerSettings,
        sessionId: String,
        worktree: WorktreeCleanup?,
    ): Result<WorktreeRemoval?> {
        val body = api.jsonBody {
            if (worktree != null) {
                put("remove_worktree", worktree.removeWorktree)
                put("delete_branch", worktree.deleteBranch)
            }
        }
        return api.post(settings, "/api/v1/sessions/$sessionId:delete", body) { responseBody ->
            json.decodeFromString<Envelope<SessionDeleteData>>(responseBody).toResult().map { it.worktree?.toDomain() }
        }
    }

    /** Closes and resumes the session on the server after another client changed it.
     * A busy session answers 40901. */
    suspend fun reloadSession(settings: ServerSettings, sessionId: String): Result<Session> =
        api.post(settings, "/api/v1/sessions/$sessionId:reload", api.jsonBody {}) { responseBody ->
            json.decodeFromString<Envelope<SessionDto>>(responseBody).toResult().map { it.toDomain() }
        }

    /** Evicts the lock another process holds on the session, e.g. a crashed client's. */
    suspend fun takeoverSession(settings: ServerSettings, sessionId: String): Result<Boolean> =
        api.post(settings, "/api/v1/sessions/$sessionId:takeover", api.jsonBody {}) { responseBody ->
            json.decodeFromString<Envelope<SessionTakeoverData>>(responseBody).toResult().map { it.takenOver }
        }

    /** Sorted here: the server's order is not relied upon. */
    suspend fun listWorkspaces(settings: ServerSettings): Result<List<Workspace>> =
        api.get(settings, "/api/v1/workspaces") { body ->
            json.decodeFromString<Envelope<WorkspaceListData>>(body).toResult().map { data ->
                data.items.map { it.toDomain() }.sortedByDescending(Workspace::lastOpenedAt)
            }
        }

    suspend fun listGitBranches(settings: ServerSettings, workspaceId: String): Result<GitBranches> =
        api.get(settings, "/api/v1/workspaces/$workspaceId/git/branches") { body ->
            json.decodeFromString<Envelope<GitBranchesDto>>(body).toResult().map { dto ->
                GitBranches(
                    isRepository = dto.isRepo,
                    headBranch = dto.headBranch,
                    branches = dto.branches.map(GitBranchDto::name),
                )
            }
        }

    /** The sessions of a workspace share its root; an empty group only has its id to show. */
    private fun SessionGroupDto.toDomain(): SessionGroup {
        val sessions = sessions.map { it.toDomain() }
        return SessionGroup(
            workspaceId = workspaceId,
            cwd = sessions.firstNotNullOfOrNull(Session::cwd) ?: workspaceId,
            sessions = sessions,
            total = total,
        )
    }

    private fun WorkspaceDto.toDomain(): Workspace = Workspace(
        id = id,
        root = root,
        name = name,
        lastOpenedAt = runCatching { Instant.parse(lastOpenedAt) }.getOrDefault(Instant.EPOCH),
    )

    private companion object {
        const val SESSION_NOT_FOUND_CODE = 40401
    }
}
