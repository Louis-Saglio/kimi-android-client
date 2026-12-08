package fr.louissaglio.kimi.android.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.chat.ModelsRepository
import fr.louissaglio.kimi.android.data.sessions.GitBranches
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.data.sessions.Session
import fr.louissaglio.kimi.android.data.sessions.SessionActivityStore
import fr.louissaglio.kimi.android.data.sessions.SessionGroup
import fr.louissaglio.kimi.android.data.sessions.SessionListCache
import fr.louissaglio.kimi.android.data.sessions.SessionListEvent
import fr.louissaglio.kimi.android.data.sessions.SessionListSocket
import fr.louissaglio.kimi.android.data.sessions.SessionPage
import fr.louissaglio.kimi.android.data.sessions.SessionsRepository
import fr.louissaglio.kimi.android.data.sessions.UnreadSessionsStore
import fr.louissaglio.kimi.android.data.sessions.Workspace
import fr.louissaglio.kimi.android.data.sessions.WorktreeCleanup
import fr.louissaglio.kimi.android.data.sessions.WorktreeRemoval
import fr.louissaglio.kimi.android.data.sessions.workspaceLabelsFor
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class SessionListViewModel @Inject constructor(
    private val sessionsRepository: SessionsRepository,
    private val settingsRepository: SettingsRepository,
    private val activityStore: SessionActivityStore,
    private val sessionListSocket: SessionListSocket,
    private val sessionListCache: SessionListCache,
    private val unreadStore: UnreadSessionsStore,
    private val modelsRepository: ModelsRepository,
) : ViewModel() {

    /** [sessions] is null until the disk cache or the first load fills it. [error] shows
     * only when there is no list to display. */
    data class UiState(
        /** The server the rows, the disk cache and the unread marks belong to; null until
         * the settings are read. */
        val serverUrl: String? = null,
        val isLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val sessions: List<Session>? = null,
        val error: String? = null,
        val hasMore: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loadMoreError: String? = null,
        val groupedView: Boolean = false,
        /** Null until the first successful grouped load. */
        val groups: List<SessionGroup>? = null,
        /** Keyed by workspace id; an entry exists only while that group's next-page load
         * runs or after it failed. */
        val groupExpansions: Map<String, GroupExpansion> = emptyMap(),
        /** Not persisted: a restart unfolds every group. */
        val foldedGroupIds: Set<String> = emptySet(),
        val showCreateDialog: Boolean = false,
        val newSessionCwd: String = "",
        val newSessionTitle: String = "",
        val newSessionCwdError: String? = null,
        val isCreating: Boolean = false,
        /** Null while unknown, failed or empty: the dialog then shows a plain text field. */
        val workspaces: List<Workspace>? = null,
        /** The branches of the known workspace [newSessionCwd] names; null while unread,
         * when the read failed and when the directory is no known workspace. */
        val newSessionBranches: GitBranches? = null,
        val newSessionInWorktree: Boolean = false,
        val newSessionSourceBranch: String? = null,
        val unreadIds: Set<String> = emptySet(),
    ) {
        /** On the state, not on [Session]: a label depends on the other rows' cwds. */
        val workspaceLabels: Map<String, String> by lazy {
            workspaceLabelsFor(sessions.orEmpty().map(Session::cwd))
        }

        val groupLabels: Map<String, String> by lazy {
            workspaceLabelsFor(groups.orEmpty().map(SessionGroup::cwd))
        }

        val hasContent: Boolean
            get() = if (groupedView) groups != null else sessions != null

        val offersWorktree: Boolean
            get() = newSessionBranches?.isRepository == true && newSessionBranches.branches.isNotEmpty()
    }

    data class GroupExpansion(
        val isLoading: Boolean = false,
        val error: String? = null,
    )

    sealed interface Effect {
        data class RefreshFailed(val message: String) : Effect
        data class CreateFailed(val message: String) : Effect
        data class SessionCreated(val session: Session) : Effect

        data class ForkFailed(val message: String) : Effect

        data class SessionForked(val session: Session) : Effect

        data class SessionArchived(val sessionId: String) : Effect

        data class ArchiveFailed(val message: String) : Effect

        data class RestoreFailed(val message: String) : Effect

        data class DeleteFailed(val message: String) : Effect

        /** The session is deleted, but its worktree or branch is not gone as asked. */
        data class WorktreeNotRemoved(val removal: WorktreeRemoval) : Effect
    }

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(UiState())

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var socketJob: Job? = null
    private val groupLoadJobs = mutableMapOf<String, Job>()

    /** The one undo slot: a later archive overwrites it, so an undo whose session id
     * does not match no-ops. */
    private var pendingArchive: RemovedRow? = null

    /** -1 / null where a list did not hold the row: grouped mode can leave the flat
     * list unloaded. */
    private data class RemovedRow(
        val session: Session,
        val flatIndex: Int,
        val groupWorkspaceId: String?,
        val groupIndex: Int,
    )

    /** A change made to the rows; a null [session] is a removal. */
    private data class RowEdit(val sessionId: String, val session: Session?, val inserts: Boolean)

    /** The row changes made since the oldest load in flight started. Each page replays
     * them as it lands: a page the server built before a socket frame must not undo it. */
    private val rowEdits = mutableListOf<RowEdit>()
    private var loadsInFlight = 0

    /** Sessions the open socket, or a load while it was open, showed running. The unread
     * dot is only for a turn the list saw end: a row's spinner can be stale, since the
     * socket is closed while the chat or another screen shows. */
    private val seenRunning = mutableSetOf<String>()

    private val recentlyAdded = RecentlyAddedSessions()

    private var branchesJob: Job? = null

    /** The workspace whose branches [UiState.newSessionBranches] holds or is reading. */
    private var branchesWorkspaceId: String? = null

    init {
        viewModelScope.launch {
            settingsRepository.serverUrl.collectLatest { serverUrl ->
                val switched = uiState.value.serverUrl != null
                if (switched) dropServer(serverUrl) else uiState.update { it.copy(serverUrl = serverUrl) }
                // A warm disk cache spares the cold-start spinner and the ON_START load.
                val cached = withContext(Dispatchers.IO) { sessionListCache.load(serverUrl) }
                if (cached != null) {
                    uiState.update { state ->
                        if (state.sessions == null) state.copy(sessions = cached.sessions, hasMore = cached.hasMore) else state
                    }
                }
                if (switched) {
                    reload()
                    if (socketJob?.isActive == true) {
                        socketJob?.cancel()
                        startSocket()
                    }
                }
                withContext(Dispatchers.IO) { unreadStore.unreadIds(serverUrl) }.collect { ids ->
                    uiState.update { it.copy(unreadIds = ids) }
                }
            }
        }
        // The single cache writer, for every mutation path of the list.
        @OptIn(FlowPreview::class)
        viewModelScope.launch(Dispatchers.IO) {
            uiState
                .map { Triple(it.serverUrl, it.sessions, it.hasMore) }
                .distinctUntilChanged()
                .debounce(CACHE_WRITE_DEBOUNCE_MS)
                .collect { (serverUrl, sessions, hasMore) ->
                    if (serverUrl == null || sessions == null) return@collect
                    sessionListCache.save(serverUrl, sessions, hasMore)
                }
        }
    }

    /** Forgets everything the previous server's list held, as a cold start would. Loads in
     * flight are cancelled before their page can land on the new server's list. */
    private fun dropServer(serverUrl: String) {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        groupLoadJobs.values.forEach(Job::cancel)
        groupLoadJobs.clear()
        recentlyAdded.clear()
        seenRunning.clear()
        pendingArchive = null
        uiState.update { UiState(serverUrl = serverUrl, groupedView = it.groupedView) }
    }

    fun onScreenStarted() {
        bumpPendingActivity()
        viewModelScope.launch {
            // Read before the content check, so the first load hits the active mode's
            // endpoint.
            val grouped = settingsRepository.isSessionListGrouped()
            if (grouped != uiState.value.groupedView) uiState.update { it.copy(groupedView = grouped) }
            // The list never refreshes itself: socket patches and the activity bump keep
            // it current, and what the socket misses waits for a manual refresh.
            if (!uiState.value.hasContent) reload()
        }
        startSocket()
    }

    fun onViewModeToggle() {
        val grouped = !uiState.value.groupedView
        uiState.update { it.copy(groupedView = grouped) }
        viewModelScope.launch { settingsRepository.setSessionListGrouped(grouped) }
        if (!uiState.value.hasContent) reload()
    }

    fun onScreenStopped() {
        socketJob?.cancel()
        socketJob = null
        seenRunning.clear()
    }

    fun clearUnread(sessionId: String) {
        val serverUrl = uiState.value.serverUrl ?: return
        unreadStore.clear(serverUrl, sessionId)
    }

    private fun startSocket() {
        if (socketJob?.isActive == true) return
        socketJob = viewModelScope.launch {
            sessionListSocket.observe(settingsRepository.current()).collect(::onSocketEvent)
        }
    }

    private suspend fun onSocketEvent(event: SessionListEvent) {
        when (event) {
            // Events in the gap are lost. This is the list's only automatic refresh.
            SessionListEvent.Reconnected -> silentRefresh()
            is SessionListEvent.SessionAdded -> {
                val session = event.session
                insertRow(session)
                if (session.isRunning) seenRunning += session.id
            }
            is SessionListEvent.SessionUpdated -> {
                val session = event.session
                replaceRow(session)
                if (session.isRunning) {
                    seenRunning += session.id
                } else if (seenRunning.remove(session.id) && event.lastTurnOutcome == "completed") {
                    // The socket only runs while the list is visible, so no chat is open
                    // on this session: the finished turn is unseen.
                    uiState.value.serverUrl?.let { unreadStore.mark(it, session.id) }
                }
            }
            is SessionListEvent.SessionRemoved -> {
                removeRow(event.sessionId)
                seenRunning -= event.sessionId
            }
            SessionListEvent.ConfigInvalidated -> modelsRepository.invalidate(settingsRepository.current())
        }
    }

    /** At its `updated_at` place (see [insertSorted]). A never-loaded flat list stays
     * null: one row would overwrite the disk cache with a partial list. */
    private fun insertRow(session: Session) {
        recordEdit(RowEdit(session.id, session, inserts = true))
        recentlyAdded.add(session)
        uiState.update { state ->
            state.copy(
                sessions = if (state.groupedView && state.sessions == null) {
                    null
                } else {
                    state.sessions?.insertSorted(session, moreToLoad = state.hasMore)
                },
                groups = state.groups?.insertSorted(session),
            )
        }
    }

    /** A workspace no group holds gets a group of its own, placed as the server orders
     * groups, by their newest session: the server's grouped answer leaves out a new
     * workspace's group while its session index lags (see [RecentlyAddedSessions]). */
    private fun List<SessionGroup>.insertSorted(session: Session): List<SessionGroup> {
        val workspaceId = session.workspaceId ?: return this
        if (none { it.workspaceId == workspaceId }) {
            val group = SessionGroup(workspaceId, cwd = session.cwd ?: workspaceId, sessions = listOf(session), total = 1)
            val index = indexOfFirst { it.sessions.firstOrNull()?.updatedAt?.isBefore(session.updatedAt) == true }
                .takeIf { it >= 0 } ?: size
            return subList(0, index) + group + subList(index, size)
        }
        return map { group ->
            if (group.workspaceId != workspaceId) return@map group
            val sessions = group.sessions.insertSorted(session, moreToLoad = group.hasMore)
            group.copy(sessions = sessions, total = group.total + sessions.size - group.sessions.size)
        }
    }

    /** The row never moves: ordering belongs to full list loads. An id the list does not
     * hold is ignored. */
    private fun replaceRow(session: Session) {
        recordEdit(RowEdit(session.id, session, inserts = false))
        uiState.update { state ->
            state.copy(
                sessions = state.sessions?.map { if (it.id == session.id) session else it },
                groups = state.groups?.map { group ->
                    if (group.sessions.none { it.id == session.id }) {
                        group
                    } else {
                        group.copy(sessions = group.sessions.map { if (it.id == session.id) session else it })
                    }
                },
            )
        }
    }

    private fun locateRow(sessionId: String): RemovedRow? {
        val state = uiState.value
        val flatIndex = state.sessions?.indexOfFirst { it.id == sessionId } ?: -1
        val group = state.groups?.firstOrNull { g -> g.sessions.any { it.id == sessionId } }
        if (flatIndex < 0 && group == null) return null
        val session = if (flatIndex >= 0) state.sessions!![flatIndex] else group!!.sessions.first { it.id == sessionId }
        return RemovedRow(session, flatIndex, group?.workspaceId, group?.sessions?.indexOfFirst { it.id == sessionId } ?: -1)
    }

    /** The flat list and the groups can both be loaded: the row leaves both. */
    private fun removeRow(sessionId: String) {
        recordEdit(RowEdit(sessionId, session = null, inserts = false))
        recentlyAdded.remove(sessionId)
        uiState.update { state ->
            state.copy(
                sessions = state.sessions?.filterNot { it.id == sessionId },
                groups = state.groups?.map { group ->
                    if (group.sessions.none { it.id == sessionId }) {
                        group
                    } else {
                        group.copy(sessions = group.sessions.filterNot { it.id == sessionId }, total = group.total - 1)
                    }
                },
            )
        }
    }

    private fun recordEdit(edit: RowEdit) {
        if (loadsInFlight > 0) rowEdits += edit
    }

    /** Runs one list load; [block] gets the index of [rowEdits] its page replays from. */
    private suspend fun trackingEdits(block: suspend (since: Int) -> Unit) {
        val since = rowEdits.size
        loadsInFlight++
        try {
            block(since)
        } finally {
            if (--loadsInFlight == 0) rowEdits.clear()
        }
    }

    private fun List<Session>.replayEdits(
        since: Int,
        moreToLoad: Boolean,
        accepts: (Session) -> Boolean = { true },
    ): List<Session> = rowEdits.drop(since).fold(this) { rows, edit ->
        val session = edit.session
        when {
            session == null -> rows.filterNot { it.id == edit.sessionId }
            rows.any { it.id == session.id } -> rows.map { if (it.id == session.id) session else it }
            edit.inserts && accepts(session) -> rows.insertSorted(session, moreToLoad)
            else -> rows
        }
    }

    private fun SessionGroup.replayEdits(since: Int): SessionGroup =
        copy(sessions = sessions.replayEdits(since, moreToLoad = hasMore) { it.workspaceId == workspaceId })

    /** Unlike a single group's replay, an insert can add a group. */
    private fun List<SessionGroup>.replayEdits(since: Int): List<SessionGroup> =
        rowEdits.drop(since).fold(this) { groups, edit ->
            val session = edit.session
            when {
                session == null -> groups.map { group ->
                    group.copy(sessions = group.sessions.filterNot { it.id == edit.sessionId })
                }
                groups.any { group -> group.sessions.any { it.id == session.id } } -> groups.map { group ->
                    group.copy(sessions = group.sessions.map { if (it.id == session.id) session else it })
                }
                edit.inserts -> groups.insertSorted(session)
                else -> groups
            }
        }

    private fun noteRunning(rows: List<Session>) {
        if (socketJob?.isActive == true) rows.filter(Session::isRunning).mapTo(seenRunning, Session::id)
    }

    fun onRetry() = reload()

    fun onPullToRefresh() = reload()

    /** [Session.updatedAt] takes the recorded instant, matching the server's bump on a
     * sent message, so the next refresh keeps the order. Groups never reorder. */
    private fun bumpPendingActivity() {
        val pending = activityStore.consumeAll()
        if (pending.isEmpty()) return
        uiState.update { state ->
            var newState = state
            state.sessions?.let { sessions ->
                val bumped = pending.entries
                    .sortedByDescending { (_, at) -> at }
                    .mapNotNull { (id, at) -> sessions.find { it.id == id }?.copy(updatedAt = at) }
                if (bumped.isNotEmpty()) {
                    val bumpedIds = bumped.mapTo(HashSet()) { it.id }
                    newState = newState.copy(sessions = bumped + sessions.filter { it.id !in bumpedIds })
                }
            }
            state.groups?.let { groups ->
                newState = newState.copy(
                    groups = groups.map { group ->
                        val bumped = group.sessions
                            .filter { it.id in pending }
                            .sortedByDescending { pending.getValue(it.id) }
                            .map { it.copy(updatedAt = pending.getValue(it.id)) }
                        if (bumped.isEmpty()) {
                            group
                        } else {
                            group.copy(sessions = bumped + group.sessions.filter { it.id !in pending })
                        }
                    },
                )
            }
            newState
        }
    }

    /** The job, not the state flag, is the re-entrancy guard: state updates are not
     * visible synchronously across dispatches. [loadJob] is checked because the silent
     * refresh sets no flag. */
    fun onEndReached() {
        val state = uiState.value
        // Groups page through [onGroupShowMore].
        if (state.groupedView) return
        if (state.isLoading || state.isRefreshing || !state.hasMore) return
        if (loadJob?.isActive == true || loadMoreJob?.isActive == true) return
        val beforeId = state.sessions?.lastOrNull()?.id ?: return
        loadMoreJob = viewModelScope.launch {
            trackingEdits { since ->
                uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
                sessionsRepository.listSessions(settingsRepository.current(), beforeId = beforeId)
                    .onSuccess { page ->
                        noteRunning(page.items)
                        uiState.update {
                            it.copy(
                                isLoadingMore = false,
                                sessions = (it.sessions.orEmpty() + page.items).distinctBy(Session::id)
                                    .replayEdits(since, moreToLoad = page.hasMore),
                                hasMore = page.hasMore,
                            )
                        }
                    }
                    .onFailure { error ->
                        uiState.update { it.copy(isLoadingMore = false, loadMoreError = error.toUserMessage()) }
                    }
            }
        }
    }

    /** The grouped fetch serves only each workspace's first page; the rest pages through
     * the session list filtered by workspace. The per-group job is the re-entrancy guard,
     * as in [onEndReached]. */
    fun onGroupShowMore(workspaceId: String) {
        if (groupLoadJobs[workspaceId]?.isActive == true) return
        val group = uiState.value.groups?.find { it.workspaceId == workspaceId } ?: return
        if (group.sessions.size >= group.total) return
        val beforeId = group.sessions.lastOrNull()?.id ?: return
        groupLoadJobs[workspaceId] = viewModelScope.launch {
            trackingEdits { since ->
                uiState.update { state ->
                    state.copy(groupExpansions = state.groupExpansions + (workspaceId to GroupExpansion(isLoading = true)))
                }
                sessionsRepository.listSessions(
                    settingsRepository.current(),
                    beforeId = beforeId,
                    workspaceId = workspaceId,
                    pageSize = GROUP_PAGE_SIZE,
                )
                    .onSuccess { page ->
                        noteRunning(page.items)
                        uiState.update { state ->
                            state.copy(
                                groupExpansions = state.groupExpansions - workspaceId,
                                groups = state.groups?.map { current ->
                                    if (current.workspaceId != workspaceId) {
                                        current
                                    } else {
                                        current.copy(sessions = (current.sessions + page.items).distinctBy(Session::id))
                                            .replayEdits(since)
                                    }
                                },
                            )
                        }
                    }
                    .onFailure { error ->
                        uiState.update { state ->
                            state.copy(
                                groupExpansions = state.groupExpansions +
                                    (workspaceId to GroupExpansion(error = error.toUserMessage())),
                            )
                        }
                    }
            }
        }
    }

    /** Expansion loads in flight keep running. */
    fun onGroupFoldToggle(workspaceId: String) = uiState.update { state ->
        state.copy(
            foldedGroupIds =
                if (workspaceId in state.foldedGroupIds) {
                    state.foldedGroupIds - workspaceId
                } else {
                    state.foldedGroupIds + workspaceId
                },
        )
    }

    /** An expansion in flight is cancelled first so its page cannot re-append the rows
     * just hidden. */
    fun onGroupShowLess(workspaceId: String) {
        groupLoadJobs.remove(workspaceId)?.cancel()
        uiState.update { state ->
            state.copy(
                groupExpansions = state.groupExpansions - workspaceId,
                groups = state.groups?.map { group ->
                    if (group.workspaceId != workspaceId || group.sessions.size <= GROUP_PAGE_SIZE) {
                        group
                    } else {
                        group.copy(sessions = group.sessions.dropLast(GROUP_PAGE_SIZE))
                    }
                },
            )
        }
    }

    /** A null [cwd] pre-fills the first of the server's workspaces once they arrive. */
    fun onNewSessionClick(cwd: String? = null) {
        uiState.update {
            it.copy(
                showCreateDialog = true,
                newSessionCwd = cwd.orEmpty(),
                newSessionTitle = "",
                newSessionCwdError = null,
                workspaces = null,
            )
        }
        forgetBranches()
        viewModelScope.launch {
            sessionsRepository.listWorkspaces(settingsRepository.current())
                .onSuccess { workspaces ->
                    if (workspaces.isEmpty()) return@onSuccess
                    uiState.update {
                        if (!it.showCreateDialog) return@update it
                        it.copy(
                            workspaces = workspaces,
                            newSessionCwd =
                                if (it.newSessionCwd.isEmpty()) {
                                    workspaces.first().root
                                } else {
                                    it.newSessionCwd
                                },
                        )
                    }
                    lookUpBranches()
                }
        }
    }

    fun onCreateDialogDismiss() {
        forgetBranches()
        uiState.update { it.copy(showCreateDialog = false) }
    }

    fun onNewSessionCwdChange(value: String) {
        uiState.update { it.copy(newSessionCwd = value, newSessionCwdError = null) }
        lookUpBranches()
    }

    fun onNewSessionEnvironmentChange(inWorktree: Boolean) =
        uiState.update { it.copy(newSessionInWorktree = inWorktree) }

    fun onNewSessionSourceBranchChange(branch: String) =
        uiState.update { it.copy(newSessionSourceBranch = branch) }

    /** The branches route takes a workspace id: a directory the server knows no
     * workspace for offers no worktree. */
    private fun lookUpBranches() {
        val state = uiState.value
        val root = state.newSessionCwd.trim().trimEnd('/')
        val workspaceId = state.workspaces?.firstOrNull { it.root.trimEnd('/') == root }?.id
        if (workspaceId == branchesWorkspaceId) return
        forgetBranches()
        branchesWorkspaceId = workspaceId ?: return
        branchesJob = viewModelScope.launch {
            sessionsRepository.listGitBranches(settingsRepository.current(), workspaceId)
                .onSuccess { branches ->
                    uiState.update {
                        it.copy(newSessionBranches = branches, newSessionSourceBranch = branches.headBranch ?: branches.branches.firstOrNull())
                    }
                }
                // The next edit naming this workspace reads again.
                .onFailure { if (branchesWorkspaceId == workspaceId) branchesWorkspaceId = null }
        }
    }

    private fun forgetBranches() {
        branchesJob?.cancel()
        branchesWorkspaceId = null
        uiState.update { it.copy(newSessionBranches = null, newSessionInWorktree = false, newSessionSourceBranch = null) }
    }

    fun onNewSessionTitleChange(value: String) =
        uiState.update { it.copy(newSessionTitle = value) }

    fun onCreateSessionConfirm() {
        val cwd = uiState.value.newSessionCwd.trim()
        val validationError = when {
            cwd.isEmpty() -> "Enter a working directory"
            !cwd.startsWith("/") -> "Path must be absolute"
            else -> null
        }
        if (validationError != null) {
            uiState.update { it.copy(newSessionCwdError = validationError) }
            return
        }
        val state = uiState.value
        val sourceBranch = state.newSessionSourceBranch.takeIf { state.offersWorktree && state.newSessionInWorktree }
        viewModelScope.launch {
            uiState.update { it.copy(isCreating = true) }
            sessionsRepository.createSession(
                settings = settingsRepository.current(),
                workspaceRoot = cwd,
                title = state.newSessionTitle.trim().ifBlank { null },
                worktreeSourceBranch = sourceBranch,
            ).onSuccess { session ->
                // Cancel in-flight loads first so a stale page landing after the
                // insert cannot drop the new row.
                loadJob?.cancel()
                loadMoreJob?.cancel()
                uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        loadMoreError = null,
                        isCreating = false,
                        showCreateDialog = false,
                    )
                }
                insertRow(session)
                _effects.send(Effect.SessionCreated(session))
            }.onFailure { error ->
                uiState.update { it.copy(isCreating = false) }
                _effects.send(Effect.CreateFailed(error.toUserMessage()))
            }
        }
    }

    /** The fork inherits the source's cwd and `updated_at`. The user stays in the list,
     * unlike the chat-screen fork. The server rejects forking a running session. */
    fun onForkSession(session: Session) {
        if (session.isRunning) return
        viewModelScope.launch {
            sessionsRepository.forkSession(settingsRepository.current(), session.id)
                .onSuccess { fork ->
                    loadJob?.cancel()
                    loadMoreJob?.cancel()
                    uiState.update { state ->
                        state.copy(isLoading = false, isRefreshing = false, isLoadingMore = false, loadMoreError = null)
                    }
                    insertRow(fork)
                    _effects.send(Effect.SessionForked(fork))
                }
                .onFailure { error ->
                    _effects.send(Effect.ForkFailed(error.toUserMessage()))
                }
        }
    }

    /** The server has no restore, so there is no undo. Unknown session means another
     * client already deleted it: the row drops with no error. [worktree] is null for a
     * session without a worktree directory. */
    fun onDeleteSession(sessionId: String, worktree: WorktreeCleanup?) {
        viewModelScope.launch {
            sessionsRepository.deleteSession(settingsRepository.current(), sessionId, worktree)
                .onSuccess { removal ->
                    removeRow(sessionId)
                    if (worktree != null && removal != null && !removal.fulfils(worktree)) {
                        _effects.send(Effect.WorktreeNotRemoved(removal))
                    }
                }
                .onFailure { error ->
                    if (error is DataError.Api && error.code == SESSION_NOT_FOUND_CODE) {
                        removeRow(sessionId)
                    } else {
                        _effects.send(Effect.DeleteFailed(error.toUserMessage()))
                    }
                }
        }
    }

    private fun WorktreeRemoval.fulfils(asked: WorktreeCleanup): Boolean = when (this) {
        is WorktreeRemoval.Removed -> branchDeleted || !asked.deleteBranch
        WorktreeRemoval.Missing -> true
        is WorktreeRemoval.KeptInUse, is WorktreeRemoval.Failed -> false
    }

    /** Lists are `updated_at`-descending, so a fork lands next to its source. An id
     * already listed moves to its place, so the app's own create echo is a no-op. A new
     * session older than every row is left out while [moreToLoad]: the next page starts
     * after the last row, so appending it would skip the sessions in between, and that
     * page brings it. */
    private fun List<Session>.insertSorted(session: Session, moreToLoad: Boolean): List<Session> {
        val rest = filter { it.id != session.id }
        val index = rest.indexOfFirst { it.updatedAt < session.updatedAt }.takeIf { it >= 0 } ?: rest.size
        if (index == rest.size && moreToLoad && rest.size == size) return this
        return rest.subList(0, index) + session + rest.subList(index, rest.size)
    }

    private val SessionGroup.hasMore: Boolean get() = sessions.size < total

    /** No busy guard: the server accepts archive in every state. The row's place is
     * read before the request: the socket's archived event can remove the row before
     * the answer arrives. */
    fun onArchiveSession(sessionId: String) {
        val row = locateRow(sessionId) ?: return
        viewModelScope.launch {
            sessionsRepository.archiveSession(settingsRepository.current(), sessionId)
                .onSuccess {
                    removeRow(sessionId)
                    pendingArchive = row
                    _effects.send(Effect.SessionArchived(sessionId))
                }
                .onFailure { error ->
                    _effects.send(Effect.ArchiveFailed(error.toUserMessage()))
                }
        }
    }

    /** `updated_at` is stable across archive and restore, so the remembered positions
     * stay sorted. */
    fun onUndoArchive(sessionId: String) {
        val removed = pendingArchive
        if (removed == null || removed.session.id != sessionId) return
        viewModelScope.launch {
            sessionsRepository.restoreSession(settingsRepository.current(), sessionId)
                .onSuccess {
                    pendingArchive = null
                    reinsertRow(removed)
                }
                .onFailure { error ->
                    _effects.send(Effect.RestoreFailed(error.toUserMessage()))
                }
        }
    }

    /** Skipped when the socket or a refresh already brought the row back. */
    private fun reinsertRow(removed: RemovedRow) {
        uiState.update { state ->
            val alreadyListed = state.sessions?.any { it.id == removed.session.id } == true ||
                state.groups?.any { group -> group.sessions.any { it.id == removed.session.id } } == true
            if (alreadyListed) return@update state
            state.copy(
                sessions = if (removed.flatIndex >= 0) {
                    state.sessions?.insertAt(removed.flatIndex, removed.session)
                } else {
                    state.sessions
                },
                groups = state.groups?.map { group ->
                    if (group.workspaceId == removed.groupWorkspaceId && removed.groupIndex >= 0) {
                        group.copy(
                            sessions = group.sessions.insertAt(removed.groupIndex, removed.session),
                            total = group.total + 1,
                        )
                    } else {
                        group
                    }
                },
            )
        }
    }

    private fun List<Session>.insertAt(index: Int, session: Session): List<Session> {
        val clamped = index.coerceIn(0, size)
        return subList(0, clamped) + session + subList(clamped, size)
    }

    /** The socket's ON_STOP/ON_START cycle does not bring restored rows back: a fresh
     * collection's first connect emits no Reconnected. */
    fun onRestoreFromArchived() = silentRefresh()

    /** Shows no progress and no error, so a reconnect while offline raises no snackbar. */
    private fun silentRefresh() {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadJob = viewModelScope.launch {
            trackingEdits { since ->
                uiState.update { it.copy(isLoadingMore = false, loadMoreError = null, groupExpansions = emptyMap()) }
                if (uiState.value.groupedView) {
                    sessionsRepository.listSessionGroups(settingsRepository.current())
                        .onSuccess { groups -> applyGroups(groups, since) }
                } else {
                    sessionsRepository.listSessions(settingsRepository.current())
                        .onSuccess { page -> applyFirstPage(page, since) }
                }
            }
        }
    }

    private fun reload() {
        // Cancel rather than skip so a pull-to-refresh during an in-flight load still completes.
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadJob = viewModelScope.launch {
            trackingEdits { since ->
                val hadContent = uiState.value.hasContent
                uiState.update {
                    it.copy(
                        isLoading = !hadContent,
                        isRefreshing = hadContent,
                        error = null,
                        isLoadingMore = false,
                        loadMoreError = null,
                        groupExpansions = emptyMap(),
                    )
                }
                if (uiState.value.groupedView) {
                    sessionsRepository.listSessionGroups(settingsRepository.current())
                        .onSuccess { groups -> applyGroups(groups, since) }
                        .onFailure { error -> onReloadFailure(error, hadContent) }
                } else {
                    sessionsRepository.listSessions(settingsRepository.current())
                        .onSuccess { page -> applyFirstPage(page, since) }
                        .onFailure { error -> onReloadFailure(error, hadContent) }
                }
            }
        }
    }

    private fun applyFirstPage(page: SessionPage, since: Int) {
        val kept = keptRows(page.items)
        val sessions = kept.fold(page.items.replayEdits(since, moreToLoad = page.hasMore)) { rows, session ->
            rows.insertSorted(session, moreToLoad = page.hasMore)
        }
        noteRunning(sessions)
        uiState.update {
            it.copy(isLoading = false, isRefreshing = false, sessions = sessions, hasMore = page.hasMore, error = null)
        }
        recheckKeptRows(kept)
    }

    private fun applyGroups(groups: List<SessionGroup>, since: Int) {
        val kept = keptRows(groups.flatMap(SessionGroup::sessions))
        val replayed = kept.fold(groups.replayEdits(since)) { rows, session -> rows.insertSorted(session) }
        replayed.forEach { noteRunning(it.sessions) }
        uiState.update { it.copy(isLoading = false, isRefreshing = false, groups = replayed, error = null) }
        recheckKeptRows(kept)
    }

    /** The recently added sessions [listed] lacks, as the list shows them now. Read from
     * the server's answer, not from a replayed page: a replayed insert is not a listing. */
    private fun keptRows(listed: List<Session>): List<Session> =
        recentlyAdded.missingFrom(listed.mapTo(HashSet(), Session::id)).map { added ->
            locateRow(added.id)?.session ?: added
        }

    /** The socket is closed while another screen shows, so a kept row can have been
     * archived or deleted unseen. */
    private fun recheckKeptRows(kept: List<Session>) {
        if (kept.isEmpty()) return
        viewModelScope.launch {
            kept.forEach { session ->
                sessionsRepository.findUnarchivedSession(settingsRepository.current(), session.id)
                    .onSuccess { current -> if (current == null) removeRow(session.id) else replaceRow(current) }
            }
        }
    }

    private suspend fun onReloadFailure(error: Throwable, hadContent: Boolean) {
        val message = error.toUserMessage()
        if (hadContent) {
            uiState.update { it.copy(isLoading = false, isRefreshing = false) }
            _effects.send(Effect.RefreshFailed(message))
        } else {
            uiState.update { it.copy(isLoading = false, isRefreshing = false, error = message) }
        }
    }

    companion object {
        private const val CACHE_WRITE_DEBOUNCE_MS = 500L

        private const val SESSION_NOT_FOUND_CODE = 40401

        /** Must equal the grouped fetch's `group.page_size`. */
        internal const val GROUP_PAGE_SIZE = 5
    }
}
