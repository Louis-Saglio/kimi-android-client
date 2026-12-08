package fr.louissaglio.kimi.android.ui.sessions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.louissaglio.kimi.android.data.sessions.GitBranches
import fr.louissaglio.kimi.android.data.sessions.Session
import fr.louissaglio.kimi.android.data.sessions.Workspace
import fr.louissaglio.kimi.android.data.sessions.WorktreeCleanup
import fr.louissaglio.kimi.android.data.sessions.WorktreeRemoval
import fr.louissaglio.kimi.android.data.sessions.displayName
import fr.louissaglio.kimi.android.ui.common.EmptyState
import fr.louissaglio.kimi.android.ui.common.ErrorState
import fr.louissaglio.kimi.android.ui.common.LoadingState
import fr.louissaglio.kimi.android.ui.common.formatTimestamp
import fr.louissaglio.kimi.android.ui.common.icons.ArchiveIcon
import fr.louissaglio.kimi.android.ui.common.icons.ForkIcon
import fr.louissaglio.kimi.android.ui.common.icons.SearchIcon
import fr.louissaglio.kimi.android.ui.common.icons.WorkspaceIcon
import fr.louissaglio.kimi.android.ui.theme.KimiTheme
import fr.louissaglio.kimi.android.ui.theme.warningColor
import java.time.Instant

@Composable
fun SessionsScreen(
    onNavigateToSettings: () -> Unit = {},
    onNavigateToChat: (Session) -> Unit = {},
    onNavigateToArchived: () -> Unit = {},
    onNavigateToSearch: () -> Unit = {},
    restoredFromArchive: Boolean = false,
    onRestoredFromArchiveConsumed: () -> Unit = {},
    viewModel: SessionListViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(restoredFromArchive) {
        if (restoredFromArchive) {
            viewModel.onRestoreFromArchived()
            onRestoredFromArchiveConsumed()
        }
    }
    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SessionListViewModel.Effect.RefreshFailed ->
                    snackbarHostState.showSnackbar(effect.message)
                is SessionListViewModel.Effect.CreateFailed ->
                    snackbarHostState.showSnackbar(effect.message)
                is SessionListViewModel.Effect.SessionCreated ->
                    onNavigateToChat(effect.session)
                is SessionListViewModel.Effect.SessionForked ->
                    snackbarHostState.showSnackbar("Session forked")
                is SessionListViewModel.Effect.ForkFailed ->
                    snackbarHostState.showSnackbar(effect.message)
                // Long, so the Undo tap stays reachable.
                is SessionListViewModel.Effect.SessionArchived -> {
                    val result = snackbarHostState.showSnackbar(
                        message = "Session archived",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.onUndoArchive(effect.sessionId)
                }
                is SessionListViewModel.Effect.ArchiveFailed ->
                    snackbarHostState.showSnackbar(effect.message)
                is SessionListViewModel.Effect.RestoreFailed ->
                    snackbarHostState.showSnackbar(effect.message)
                is SessionListViewModel.Effect.DeleteFailed ->
                    snackbarHostState.showSnackbar(effect.message)
                is SessionListViewModel.Effect.WorktreeNotRemoved ->
                    snackbarHostState.showSnackbar(
                        message = effect.removal.message(),
                        duration = SnackbarDuration.Long,
                    )
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onScreenStarted() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onScreenStopped() }
    SessionsContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onNavigateToSettings = onNavigateToSettings,
        onNavigateToArchived = onNavigateToArchived,
        onNavigateToSearch = onNavigateToSearch,
        onSessionClick = { session ->
            viewModel.clearUnread(session.id)
            onNavigateToChat(session)
        },
        onRetry = viewModel::onRetry,
        onPullToRefresh = viewModel::onPullToRefresh,
        onEndReached = viewModel::onEndReached,
        onViewModeToggle = viewModel::onViewModeToggle,
        onGroupShowMore = viewModel::onGroupShowMore,
        onGroupShowLess = viewModel::onGroupShowLess,
        onGroupFoldToggle = viewModel::onGroupFoldToggle,
        onNewSessionClick = viewModel::onNewSessionClick,
        onNewSessionCwdChange = viewModel::onNewSessionCwdChange,
        onNewSessionTitleChange = viewModel::onNewSessionTitleChange,
        onNewSessionEnvironmentChange = viewModel::onNewSessionEnvironmentChange,
        onNewSessionSourceBranchChange = viewModel::onNewSessionSourceBranchChange,
        onCreateDialogDismiss = viewModel::onCreateDialogDismiss,
        onCreateSessionConfirm = viewModel::onCreateSessionConfirm,
        onForkSession = viewModel::onForkSession,
        onArchiveSession = viewModel::onArchiveSession,
        onDeleteSession = viewModel::onDeleteSession,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionsContent(
    uiState: SessionListViewModel.UiState,
    snackbarHostState: SnackbarHostState,
    onNavigateToSettings: () -> Unit,
    onNavigateToArchived: () -> Unit,
    onNavigateToSearch: () -> Unit,
    onSessionClick: (Session) -> Unit,
    onRetry: () -> Unit,
    onPullToRefresh: () -> Unit,
    onEndReached: () -> Unit,
    onViewModeToggle: () -> Unit,
    onGroupShowMore: (String) -> Unit,
    onGroupShowLess: (String) -> Unit,
    onGroupFoldToggle: (String) -> Unit,
    onNewSessionClick: (String?) -> Unit,
    onNewSessionCwdChange: (String) -> Unit,
    onNewSessionTitleChange: (String) -> Unit,
    onNewSessionEnvironmentChange: (Boolean) -> Unit,
    onNewSessionSourceBranchChange: (String) -> Unit,
    onCreateDialogDismiss: () -> Unit,
    onCreateSessionConfirm: () -> Unit,
    onForkSession: (Session) -> Unit,
    onArchiveSession: (String) -> Unit,
    onDeleteSession: (String, WorktreeCleanup?) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Kimi Code") },
                actions = {
                    IconButton(onClick = onNavigateToSearch) {
                        Icon(SearchIcon, contentDescription = "Search messages")
                    }
                    // The icon shows the mode a tap switches to.
                    IconButton(onClick = onViewModeToggle) {
                        Icon(
                            imageVector =
                                if (uiState.groupedView) Icons.AutoMirrored.Filled.List else WorkspaceIcon,
                            contentDescription =
                                if (uiState.groupedView) "Show flat session list" else "Group sessions by workspace",
                        )
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                    var menuExpanded by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Archived sessions") },
                                onClick = {
                                    menuExpanded = false
                                    onNavigateToArchived()
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { onNewSessionClick(null) }) {
                Icon(Icons.Filled.Add, contentDescription = "New session")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = onPullToRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                !uiState.hasContent && uiState.error != null ->
                    // verticalScroll lets the static state reach pull-to-refresh's nested scroll.
                    ErrorState(
                        uiState.error,
                        onRetry,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                !uiState.hasContent ->
                    LoadingState()
                uiState.groupedView && uiState.groups!!.isEmpty() ->
                    EmptyState("No sessions yet", modifier = Modifier.verticalScroll(rememberScrollState()))
                !uiState.groupedView && uiState.sessions!!.isEmpty() ->
                    EmptyState("No sessions yet", modifier = Modifier.verticalScroll(rememberScrollState()))
                uiState.groupedView -> GroupedSessionList(
                    uiState,
                    onSessionClick,
                    onGroupShowMore,
                    onGroupShowLess,
                    onGroupFoldToggle,
                    onNewSessionClick,
                    onForkSession,
                    onArchiveSession,
                    onDeleteSession,
                )
                else -> SessionList(uiState, onSessionClick, onEndReached, onForkSession, onArchiveSession, onDeleteSession)
            }
        }
        if (uiState.showCreateDialog) {
            CreateSessionDialog(
                uiState = uiState,
                onCwdChange = onNewSessionCwdChange,
                onTitleChange = onNewSessionTitleChange,
                onEnvironmentChange = onNewSessionEnvironmentChange,
                onSourceBranchChange = onNewSessionSourceBranchChange,
                onDismiss = onCreateDialogDismiss,
                onConfirm = onCreateSessionConfirm,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateSessionDialog(
    uiState: SessionListViewModel.UiState,
    onCwdChange: (String) -> Unit,
    onTitleChange: (String) -> Unit,
    onEnvironmentChange: (Boolean) -> Unit,
    onSourceBranchChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New session") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val workspaces = uiState.workspaces
                if (workspaces == null) {
                    OutlinedTextField(
                        value = uiState.newSessionCwd,
                        onValueChange = onCwdChange,
                        label = { Text("Working directory") },
                        isError = uiState.newSessionCwdError != null,
                        supportingText = { uiState.newSessionCwdError?.let { Text(it) } },
                        singleLine = true,
                    )
                } else {
                    var expanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                        OutlinedTextField(
                            value = uiState.newSessionCwd,
                            onValueChange = onCwdChange,
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, enabled = true),
                            label = { Text("Working directory") },
                            isError = uiState.newSessionCwdError != null,
                            supportingText = { uiState.newSessionCwdError?.let { Text(it) } },
                            singleLine = true,
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        )
                        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            workspaces.forEach { workspace ->
                                DropdownMenuItem(
                                    text = { WorkspaceMenuItem(workspace) },
                                    onClick = {
                                        onCwdChange(workspace.root)
                                        expanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = uiState.newSessionTitle,
                    onValueChange = onTitleChange,
                    label = { Text("Title (optional)") },
                    singleLine = true,
                )
                val branches = uiState.newSessionBranches
                if (uiState.offersWorktree && branches != null) {
                    EnvironmentChoice(
                        inWorktree = uiState.newSessionInWorktree,
                        branches = branches.branches,
                        sourceBranch = uiState.newSessionSourceBranch,
                        onEnvironmentChange = onEnvironmentChange,
                        onSourceBranchChange = onSourceBranchChange,
                    )
                } else if (branches?.isRepository == false) {
                    Text(
                        text = "The current project is not a Git repository.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !uiState.isCreating) {
                if (uiState.isCreating) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                } else {
                    Text("Create")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !uiState.isCreating) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnvironmentChoice(
    inWorktree: Boolean,
    branches: List<String>,
    sourceBranch: String?,
    onEnvironmentChange: (Boolean) -> Unit,
    onSourceBranchChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Environment", style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !inWorktree,
                onClick = { onEnvironmentChange(false) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) { Text("Local") }
            SegmentedButton(
                selected = inWorktree,
                onClick = { onEnvironmentChange(true) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) { Text("Worktree") }
        }
        Text(
            text = if (inWorktree) {
                "A separate checkout of the project on a new branch, for this session alone"
            } else {
                "Work directly in the project directory"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (inWorktree) {
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = sourceBranch.orEmpty(),
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true),
                    label = { Text("Source branch") },
                    singleLine = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    branches.forEach { branch ->
                        DropdownMenuItem(
                            text = { Text(branch, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = {
                                onSourceBranchChange(branch)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceMenuItem(workspace: Workspace) {
    Column {
        // The workspace at root "/" comes with an empty name.
        Text(
            text = workspace.name.ifBlank { workspace.root },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = workspace.root,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SessionList(
    uiState: SessionListViewModel.UiState,
    onSessionClick: (Session) -> Unit,
    onEndReached: () -> Unit,
    onForkSession: (Session) -> Unit,
    onArchiveSession: (String) -> Unit,
    onDeleteSession: (String, WorktreeCleanup?) -> Unit,
) {
    val sessions = uiState.sessions.orEmpty()
    val listState = rememberLazyListState()
    val endReached by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            lastVisibleIndex >= layoutInfo.totalItemsCount - LOAD_MORE_THRESHOLD
        }
    }
    LaunchedEffect(endReached) { if (endReached) onEndReached() }
    StayAtTopWhenRowsArriveAbove(listState, firstKey = sessions.firstOrNull()?.id)
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(sessions, key = Session::id, contentType = { it::class }) { session ->
            SessionRow(
                session,
                workspaceLabel = session.cwd?.let(uiState.workspaceLabels::get),
                hasUnread = session.id in uiState.unreadIds,
                onClick = { onSessionClick(session) },
                onFork = { onForkSession(session) },
                onArchive = { onArchiveSession(session.id) },
                onDelete = { cleanup -> onDeleteSession(session.id, cleanup) },
            )
        }
        if (uiState.isLoadingMore || uiState.loadMoreError != null) {
            item(key = "load_more_footer", contentType = "footer") {
                LoadMoreFooter(error = uiState.loadMoreError, onRetry = onEndReached)
            }
        }
    }
}

@Composable
private fun GroupedSessionList(
    uiState: SessionListViewModel.UiState,
    onSessionClick: (Session) -> Unit,
    onGroupShowMore: (String) -> Unit,
    onGroupShowLess: (String) -> Unit,
    onGroupFoldToggle: (String) -> Unit,
    onNewSessionClick: (String?) -> Unit,
    onForkSession: (Session) -> Unit,
    onArchiveSession: (String) -> Unit,
    onDeleteSession: (String, WorktreeCleanup?) -> Unit,
) {
    val listState = rememberLazyListState()
    StayAtTopWhenRowsArriveAbove(listState, firstKey = uiState.groups?.firstOrNull()?.workspaceId)
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        uiState.groups.orEmpty().forEach { group ->
            val folded = group.workspaceId in uiState.foldedGroupIds
            item(key = "header_${group.workspaceId}", contentType = "header") {
                GroupHeader(
                    label = uiState.groupLabels[group.cwd] ?: group.cwd,
                    total = group.total,
                    folded = folded,
                    onToggleFold = { onGroupFoldToggle(group.workspaceId) },
                    onNewSession = { onNewSessionClick(group.cwd) },
                )
            }
            if (!folded) {
                items(group.sessions, key = Session::id, contentType = { it::class }) { session ->
                    SessionRow(
                        session,
                        workspaceLabel = null,
                        hasUnread = session.id in uiState.unreadIds,
                        onClick = { onSessionClick(session) },
                        onFork = { onForkSession(session) },
                        onArchive = { onArchiveSession(session.id) },
                        onDelete = { cleanup -> onDeleteSession(session.id, cleanup) },
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }
                val canShowMore = group.sessions.size < group.total
                val canShowLess = group.sessions.size > SessionListViewModel.GROUP_PAGE_SIZE
                if (canShowMore || canShowLess) {
                    item(key = "footer_${group.workspaceId}", contentType = "footer") {
                        val expansion = uiState.groupExpansions[group.workspaceId]
                        GroupFooter(
                            canShowMore = canShowMore,
                            isLoading = expansion?.isLoading == true,
                            error = expansion?.error,
                            onShowMore = { onGroupShowMore(group.workspaceId) },
                            onShowLess = if (canShowLess) ({ onGroupShowLess(group.workspaceId) }) else null,
                        )
                    }
                }
            }
        }
    }
}

/**
 * A `LazyColumn` keeps its first visible item in place, so rows inserted above a list that
 * shows its top would land out of view: when [firstKey] changes while the list shows its
 * top, the new first row is put there. [LazyListState.requestScrollToItem] stops a scroll
 * in progress, hence only on a change of [firstKey].
 */
@Composable
private fun StayAtTopWhenRowsArriveAbove(listState: LazyListState, firstKey: Any?) {
    val atTop by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
    }
    // Composition runs before the layout that applies the new rows: atTop still describes
    // the rows the user sees.
    remember(firstKey) { if (atTop) listState.requestScrollToItem(0) }
}

/** The label keeps the plain text color: primary reads as a link. */
@Composable
private fun GroupHeader(
    label: String,
    total: Int,
    folded: Boolean,
    onToggleFold: () -> Unit,
    onNewSession: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleFold)
            .padding(start = 16.dp, top = 8.dp, end = 4.dp),
    ) {
        Icon(WorkspaceIcon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(
            text = "$label ($total)",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp),
        )
        IconButton(onClick = onNewSession) {
            Icon(Icons.Filled.Add, contentDescription = "New session in $label")
        }
        Icon(
            imageVector = if (folded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
            contentDescription = if (folded) "Unfold $label" else "Fold $label",
        )
    }
}

@Composable
internal fun LoadMoreFooter(error: String?, onRetry: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error == null) {
            CircularProgressIndicator(Modifier.size(24.dp))
        } else {
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onRetry) { Text("Retry") }
        }
    }
}

@Composable
private fun GroupFooter(
    canShowMore: Boolean,
    isLoading: Boolean,
    error: String?,
    onShowMore: () -> Unit,
    onShowLess: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            isLoading -> CircularProgressIndicator(Modifier.size(24.dp))
            error != null -> {
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onShowMore) { Text("Retry") }
            }
            canShowMore -> TextButton(onClick = onShowMore) { Text("Show more") }
        }
        if (onShowLess != null) {
            TextButton(onClick = onShowLess) { Text("Show less") }
        }
    }
}

@Composable
internal fun SessionRow(
    session: Session,
    workspaceLabel: String?,
    hasUnread: Boolean,
    onClick: () -> Unit,
    onFork: () -> Unit,
    onArchive: () -> Unit,
    onDelete: (WorktreeCleanup?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var fullNameShown by remember { mutableStateOf(false) }
    var deleteConfirmShown by remember { mutableStateOf(false) }
    if (fullNameShown) {
        SessionFullNameDialog(
            session = session,
            onFork = onFork,
            onArchive = onArchive,
            onDelete = { deleteConfirmShown = true },
            onDismiss = { fullNameShown = false },
        )
    }
    if (deleteConfirmShown) {
        DeleteSessionConfirmDialog(
            session = session,
            onConfirm = { cleanup ->
                deleteConfirmShown = false
                onDelete(cleanup)
            },
            onDismiss = { deleteConfirmShown = false },
        )
    }
    ListItem(
        headlineContent = {
            Text(
                text = session.displayName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text(
                text = listOfNotNull(workspaceLabel, formatTimestamp(session.updatedAt)).joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            when {
                // A session blocked on an approval or question is not making progress.
                session.isAwaitingInteraction -> NeedsAttentionBadge()
                session.isRunning -> CircularProgressIndicator(
                    modifier = Modifier
                        .size(14.dp)
                        .semantics { contentDescription = "Session running" },
                    strokeWidth = 2.dp,
                )
                session.isLastTurnInterrupted -> InterruptedBadge()
                hasUnread -> Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .semantics { contentDescription = "Session has unread activity" },
                )
            }
        },
        modifier = modifier.combinedClickable(
            onClick = onClick,
            onLongClick = { fullNameShown = true },
        ),
    )
}

@Composable
private fun SessionFullNameDialog(
    session: Session,
    onFork: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column {
                SelectionContainer {
                    // displayName without its basename shortening.
                    Text(session.title?.takeIf { it.isNotBlank() } ?: session.cwd ?: session.id)
                }
                DialogActionRow(
                    icon = ForkIcon,
                    label = "Fork session",
                    enabled = !session.isRunning,
                    onClick = {
                        onDismiss()
                        onFork()
                    },
                )
                DialogActionRow(
                    icon = ArchiveIcon,
                    label = "Archive",
                    onClick = {
                        onDismiss()
                        onArchive()
                    },
                )
                // The server drains a running session's work first: the call may take a moment.
                DialogActionRow(
                    icon = Icons.Filled.Delete,
                    label = "Delete",
                    destructive = true,
                    onClick = {
                        onDismiss()
                        onDelete()
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/** Only delete confirms: archive has an undo, deletion has none. A session with a
 * worktree directory also asks what to do with it; [onConfirm] gets null otherwise. */
@Composable
private fun DeleteSessionConfirmDialog(
    session: Session,
    onConfirm: (WorktreeCleanup?) -> Unit,
    onDismiss: () -> Unit,
) {
    val worktree = session.worktree?.takeIf { it.hasDirectory }
    var removeWorktree by rememberSaveable { mutableStateOf(true) }
    var deleteBranch by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column {
                Text("Delete session \"${session.displayName}\"? This cannot be undone.")
                if (worktree != null) {
                    Spacer(Modifier.height(8.dp))
                    CheckboxRow(
                        label = "Also remove its worktree",
                        supportingText = "Uncommitted changes in it are lost.",
                        checked = removeWorktree,
                        onCheckedChange = { removeWorktree = it },
                    )
                    // The server deletes the branch only along with the worktree.
                    CheckboxRow(
                        label = worktree.branch?.let { "Also delete branch $it" } ?: "Also delete its branch",
                        checked = removeWorktree && deleteBranch,
                        enabled = removeWorktree,
                        onCheckedChange = { deleteBranch = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(worktree?.let { WorktreeCleanup(removeWorktree, removeWorktree && deleteBranch) })
                },
            ) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun CheckboxRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    supportingText: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) LocalContentColor.current else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
            supportingText?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun WorktreeRemoval.message(): String = when (this) {
    is WorktreeRemoval.KeptInUse ->
        if (otherSessions == 1) {
            "Session deleted. Its worktree is kept: another session works in it."
        } else {
            "Session deleted. Its worktree is kept: $otherSessions other sessions work in it."
        }
    is WorktreeRemoval.Failed ->
        "Session deleted, but its worktree could not be removed" +
            (output?.lines()?.lastOrNull(String::isNotBlank)?.let { ": ${it.trim()}" } ?: ".")
    is WorktreeRemoval.Removed -> "Session deleted with its worktree. Its branch is kept."
    WorktreeRemoval.Missing -> "Session deleted. Its worktree was already gone."
}

@Composable
private fun DialogActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    // onSurface at 38% is the M3 disabled content color.
    val color = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        destructive -> MaterialTheme.colorScheme.error
        else -> LocalContentColor.current
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Text(label, color = color)
    }
}

@Composable
private fun NeedsAttentionBadge() {
    Badge(modifier = Modifier.semantics { contentDescription = "Needs attention" }) {
        Text("!")
    }
}

/** Warning amber, not the error color: a triage hint, not an alarm. */
@Composable
private fun InterruptedBadge() {
    Icon(
        imageVector = Icons.Filled.Warning,
        contentDescription = "Last turn did not complete",
        tint = MaterialTheme.warningColor,
        modifier = Modifier.size(14.dp),
    )
}

/** In rows from the end of the list. */
internal const val LOAD_MORE_THRESHOLD = 3

@Preview
@Composable
private fun SessionsContentPreview() {
    KimiTheme {
        SessionsContent(
            uiState = SessionListViewModel.UiState(
                sessions = listOf(
                    Session("session_1", "wd_android", "Build an Android clone", "/home/user/kimi-android-client", Instant.now(), isRunning = true, isAwaitingInteraction = true),
                    Session("session_2", "wd_spike", null, "/tmp/spike", Instant.now(), isRunning = false, isAwaitingInteraction = false),
                    Session("session_3", "wd_android", "Protocol drift check", "/home/user/kimi-android-client", Instant.now(), isRunning = true, isAwaitingInteraction = false),
                    Session("session_4", "wd_spike", "Aborted migration run", "/tmp/spike", Instant.now(), isRunning = false, isAwaitingInteraction = false, isLastTurnInterrupted = true),
                ),
                unreadIds = setOf("session_2"),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onNavigateToSettings = {},
            onNavigateToArchived = {},
            onNavigateToSearch = {},
            onSessionClick = {},
            onRetry = {},
            onPullToRefresh = {},
            onEndReached = {},
            onViewModeToggle = {},
            onGroupShowMore = {},
            onGroupShowLess = {},
            onGroupFoldToggle = {},
            onNewSessionClick = {},
            onNewSessionCwdChange = {},
            onNewSessionTitleChange = {},
            onNewSessionEnvironmentChange = {},
            onNewSessionSourceBranchChange = {},
            onCreateDialogDismiss = {},
            onCreateSessionConfirm = {},
            onForkSession = {},
            onArchiveSession = {},
            onDeleteSession = { _, _ -> },
        )
    }
}

@Preview
@Composable
private fun CreateSessionDialogPreview() {
    KimiTheme {
        CreateSessionDialog(
            uiState = SessionListViewModel.UiState(
                showCreateDialog = true,
                newSessionCwd = "/home/user",
                newSessionCwdError = "Path must be absolute",
                newSessionBranches = GitBranches(isRepository = true, headBranch = "main", branches = listOf("main")),
                newSessionInWorktree = true,
                newSessionSourceBranch = "main",
            ),
            onCwdChange = {},
            onTitleChange = {},
            onEnvironmentChange = {},
            onSourceBranchChange = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
