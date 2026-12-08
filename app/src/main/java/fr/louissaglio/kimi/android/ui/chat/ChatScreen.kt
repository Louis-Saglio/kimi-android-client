package fr.louissaglio.kimi.android.ui.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.louissaglio.kimi.android.data.chat.BashTimeout
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ContextUsage
import fr.louissaglio.kimi.android.data.chat.PendingQuestion
import fr.louissaglio.kimi.android.data.chat.ServerModel
import fr.louissaglio.kimi.android.data.chat.SessionNotice
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import fr.louissaglio.kimi.android.data.chat.asCardModel
import fr.louissaglio.kimi.android.data.chat.bashCommandOf
import fr.louissaglio.kimi.android.data.chat.bashDescriptionOf
import fr.louissaglio.kimi.android.data.sessions.Session
import fr.louissaglio.kimi.android.data.sessions.SessionWorktree
import fr.louissaglio.kimi.android.ui.common.EmptyState
import fr.louissaglio.kimi.android.ui.common.ErrorState
import fr.louissaglio.kimi.android.ui.common.LoadingState
import fr.louissaglio.kimi.android.ui.common.icons.SearchIcon
import fr.louissaglio.kimi.android.ui.theme.KimiTheme
import java.time.Instant
import kotlinx.coroutines.delay

@Composable
fun ChatScreen(
    onNavigateBack: () -> Unit,
    onNavigateToSubagent: (sessionId: String, subagentId: String) -> Unit = { _, _ -> },
    onNavigateToSwarm: (sessionId: String, toolCallId: String) -> Unit = { _, _ -> },
    onNavigateToJob: (
        sessionId: String,
        taskId: String,
        budgetSeconds: Int?,
        budgetIsDefault: Boolean,
        timedOut: Boolean,
        description: String?,
        command: String?,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
    /** The payload goes through ToolContentStore: it is too large for nav arguments. */
    onNavigateToEditDiff: (toolCallId: String, payload: ToolPayload.Edit) -> Unit = { _, _ -> },
    onNavigateToFileContent: (toolCallId: String, payload: ToolPayload, output: String) -> Unit = { _, _, _ -> },
    onNavigateToChat: (session: Session) -> Unit = {},
    onNavigateToTurnChanges: (sessionId: String, turnNumber: Int) -> Unit = { _, _ -> },
    onNavigateToSearch: (sessionId: String, sessionTitle: String?) -> Unit = { _, _ -> },
    onOpenCompactionSummary: (ChatItem.CompactionDivider) -> Unit = {},
    /** A sub-agent page's Continue, handed back as a nav result; consumed once. */
    resumePrefill: String? = null,
    onResumePrefillConsumed: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    // The second consecutive 40931 opens this destructive dialog instead of a snackbar.
    var occupiedWarning by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // GetContent would silently keep only the last of multi-selected files.
    val attachLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        viewModel.onAttachmentsPicked(uris)
    }
    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ChatViewModel.Effect.SendFailed -> {
                    val result = snackbarHostState.showSnackbar(
                        message = effect.message,
                        actionLabel = "Retry",
                        duration = SnackbarDuration.Short,
                    )
                    // The typed text stays in the UiState, so Retry re-sends it.
                    if (result == SnackbarResult.ActionPerformed) viewModel.onSend()
                }
                is ChatViewModel.Effect.SessionReloaded -> {
                    val result = snackbarHostState.showSnackbar(
                        message = effect.message,
                        actionLabel = "Retry",
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.onSend()
                }
                is ChatViewModel.Effect.SessionOccupied -> {
                    if (effect.canTakeOver) {
                        occupiedWarning = effect.message
                    } else {
                        val result = snackbarHostState.showSnackbar(
                            message = effect.message,
                            actionLabel = "Retry",
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) viewModel.onSend()
                    }
                }
                is ChatViewModel.Effect.OpenFile ->
                    if (!openWithOtherApp(context, effect.contentUri, effect.mimeType)) {
                        viewModel.onOpenAttachmentFailed(effect.name)
                    }
                is ChatViewModel.Effect.SessionForked -> onNavigateToChat(effect.session)
                is ChatViewModel.Effect.OpenTurnChanges ->
                    onNavigateToTurnChanges(uiState.sessionId, effect.turnNumber)
                else -> snackbarHostState.showSnackbar(effect.message)
            }
        }
    }
    // The session socket stays collected while this screen or one of its sub-agent or
    // job pages is visible.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onScreenStarted() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onScreenStopped() }
    LaunchedEffect(resumePrefill) {
        if (resumePrefill != null) {
            viewModel.onInputChange(resumePrefill)
            onResumePrefillConsumed()
        }
    }
    // Callbacks into the lazy list are remembered: a fresh one per recomposition defeats
    // item skipping, and the compiler auto-remembers only captures it proves stable.
    val fullScreenImageState = remember { mutableStateOf<ChatMessage.Part.Image?>(null) }
    var fullScreenImage by fullScreenImageState
    val onImageClick = remember { { image: ChatMessage.Part.Image -> fullScreenImageState.value = image } }
    val onAttach = remember(attachLauncher) { { attachLauncher.launch("*/*") } }
    val onOpenAttachment: (ChatMessage.Part.Attachment) -> Unit =
        remember(viewModel) { viewModel::onOpenAttachment }
    val loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray? =
        remember(viewModel) { viewModel::imageBytes }
    val sessionId = uiState.sessionId
    val onOpenSubagent = remember(onNavigateToSubagent, sessionId) {
        { subagentId: String -> onNavigateToSubagent(sessionId, subagentId) }
    }
    val onContinueSubagent = remember(viewModel) { viewModel::onInputChange }
    val onOpenSwarm = remember(onNavigateToSwarm, sessionId) {
        { toolCallId: String -> onNavigateToSwarm(sessionId, toolCallId) }
    }
    // The call input is the only wire location of the timeout. A jobs-sheet entry can
    // outlive its timeline row; null fields are left to the job screen's own fetch.
    val timelineItems = uiState.items
    val jobs = uiState.jobs
    val onOpenJob = remember(onNavigateToJob, sessionId, timelineItems, jobs) {
        { taskId: String ->
            val row = timelineItems?.filterIsInstance<ChatItem.ToolGroup>()
                ?.flatMap { it.tools }
                ?.firstOrNull { it.bashTaskId == taskId }
            val timeout = row?.let { BashTimeout(it.timeoutSeconds, it.timeoutDisabled) }
            val job = jobs.firstOrNull { it.taskId == taskId }
            onNavigateToJob(
                sessionId,
                taskId,
                timeout?.effectiveSeconds,
                timeout?.isDefault ?: false,
                job?.timedOut == true,
                row?.let { bashDescriptionOf(it.name, it.input) } ?: job?.description,
                row?.let { bashCommandOf(it.name, it.input) },
            )
        }
    }
    val sessionLabel = uiState.sessionLabel
    val onOpenSearch = remember(onNavigateToSearch, sessionId, sessionLabel) {
        { onNavigateToSearch(sessionId, sessionLabel) }
    }
    val onQuestionRowTapped = remember(viewModel) { viewModel::onQuestionRowTapped }
    val onHistoryTopReached = remember(viewModel) { viewModel::onHistoryTopReached }
    val onContinueTurn = remember(viewModel) { viewModel::onContinueTurn }
    val onCancelQueuedPrompt = remember(viewModel) { viewModel::onCancelQueuedPrompt }
    ChatContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onRetry = viewModel::onRetry,
        onDismissNotice = viewModel::onDismissNotice,
        onHistoryTopReached = onHistoryTopReached,
        onContinueTurn = onContinueTurn,
        onCancelQueuedPrompt = onCancelQueuedPrompt,
        onInputChange = viewModel::onInputChange,
        onSend = viewModel::onSend,
        onStop = viewModel::onStop,
        onAllow = viewModel::onAllow,
        onAllowForSession = viewModel::onAllowForSession,
        onDeny = viewModel::onDeny,
        onQuestionOptionPicked = viewModel::onQuestionOptionPicked,
        onQuestionOptionToggled = viewModel::onQuestionOptionToggled,
        onQuestionOtherTextChange = viewModel::onQuestionOtherTextChange,
        onQuestionNext = viewModel::onQuestionNext,
        onQuestionBack = viewModel::onQuestionBack,
        onSubmitQuestion = viewModel::onSubmitQuestion,
        onDismissQuestion = viewModel::onDismissQuestion,
        onMinimizeQuestion = viewModel::onMinimizeQuestion,
        onCloseResolvedQuestion = viewModel::onCloseResolvedQuestion,
        onResolvedQuestionNext = viewModel::onResolvedQuestionNext,
        onResolvedQuestionBack = viewModel::onResolvedQuestionBack,
        onQuestionRowTapped = onQuestionRowTapped,
        onModelSelected = viewModel::onModelPicked,
        onEffortSelected = viewModel::onEffortPicked,
        onModelSwitchConfirmed = viewModel::onModelSwitchConfirmed,
        onModelSwitchDismissed = viewModel::onModelSwitchDismissed,
        onEffortSwitchConfirmed = viewModel::onEffortSwitchConfirmed,
        onEffortSwitchDismissed = viewModel::onEffortSwitchDismissed,
        onPermissionModeSelected = viewModel::onPermissionModeSelected,
        onSwarmModeToggle = viewModel::onSwarmModeToggled,
        onOpenCompactionSummary = onOpenCompactionSummary,
        onAttach = onAttach,
        onAttachmentRemoved = viewModel::onAttachmentRemoved,
        onImageClick = onImageClick,
        onOpenAttachment = onOpenAttachment,
        loadImageBytes = loadImageBytes,
        onOpenSubagent = onOpenSubagent,
        onContinueSubagent = onContinueSubagent,
        onOpenJob = onOpenJob,
        onOpenEditDiff = onNavigateToEditDiff,
        onOpenFileContent = onNavigateToFileContent,
        onOpenSwarm = onOpenSwarm,
        onCompact = viewModel::onCompact,
        onContextDetailsOpened = viewModel::onContextDetailsOpened,
        onFork = viewModel::onFork,
        onFilesChanged = viewModel::onFilesChanged,
        onCancelJob = viewModel::onCancelJob,
        onCancelJobs = viewModel::onCancelJobs,
        onOpenSearch = onOpenSearch,
        onWorktreeAction = viewModel::onWorktreeAction,
    )
    fullScreenImage?.let { image ->
        FullScreenImageViewer(
            image = image,
            loadImageBytes = loadImageBytes,
            onDismiss = { fullScreenImage = null },
        )
    }
    occupiedWarning?.let { message ->
        AlertDialog(
            onDismissRequest = { occupiedWarning = null },
            title = { Text("Session in use") },
            text = {
                Column {
                    Text(message)
                    Text(
                        text = "Taking over a session that is still running elsewhere can " +
                            "interleave the history. Only take over when the other client is gone.",
                        modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        occupiedWarning = null
                        viewModel.onTakeOverSession()
                    },
                ) {
                    Text("Take over", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        occupiedWarning = null
                        viewModel.onSend()
                    },
                ) {
                    Text("Retry")
                }
            },
        )
    }
}

private fun openWithOtherApp(context: Context, uri: Uri, mimeType: String): Boolean = try {
    context.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
    true
} catch (e: ActivityNotFoundException) {
    false
}

@Composable
private fun StatusBanner(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            text = text,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A server notice stays until dismissed: it may explain why a turn stopped. Its
 * detail shows under the title, as on the web client. */
@Composable
private fun NoticeBanner(notice: SessionNotice, onDismiss: () -> Unit) {
    val error = notice.level == SessionNotice.Level.Error
    Surface(
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
            ) {
                Text(
                    text = notice.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                notice.detail?.let { detail ->
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss notice")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatContent(
    uiState: ChatViewModel.UiState,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onRetry: () -> Unit,
    onDismissNotice: () -> Unit = {},
    onHistoryTopReached: () -> Unit = {},
    onContinueTurn: () -> Unit = {},
    onCancelQueuedPrompt: (String) -> Unit = {},
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAllow: () -> Unit,
    onAllowForSession: () -> Unit,
    onDeny: (feedback: String) -> Unit,
    onQuestionOptionPicked: (itemId: String, optionId: String) -> Unit,
    onQuestionOptionToggled: (itemId: String, optionId: String) -> Unit,
    onQuestionOtherTextChange: (itemId: String, text: String) -> Unit,
    onQuestionNext: () -> Unit,
    onQuestionBack: () -> Unit,
    onSubmitQuestion: () -> Unit,
    onDismissQuestion: () -> Unit,
    onMinimizeQuestion: () -> Unit,
    onCloseResolvedQuestion: () -> Unit,
    onResolvedQuestionNext: () -> Unit,
    onResolvedQuestionBack: () -> Unit,
    onQuestionRowTapped: (toolCallId: String, input: String, output: String) -> Unit,
    onModelSelected: (String) -> Unit,
    onEffortSelected: (String) -> Unit,
    onModelSwitchConfirmed: () -> Unit = {},
    onModelSwitchDismissed: () -> Unit = {},
    onEffortSwitchConfirmed: () -> Unit = {},
    onEffortSwitchDismissed: () -> Unit = {},
    onPermissionModeSelected: (PermissionMode) -> Unit,
    onSwarmModeToggle: () -> Unit,
    onOpenCompactionSummary: (ChatItem.CompactionDivider) -> Unit = {},
    onAttach: () -> Unit,
    onAttachmentRemoved: (String) -> Unit,
    onImageClick: (ChatMessage.Part.Image) -> Unit,
    onOpenAttachment: (ChatMessage.Part.Attachment) -> Unit,
    loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray?,
    onOpenSubagent: (String) -> Unit = {},
    onContinueSubagent: (String) -> Unit = {},
    onOpenJob: (String) -> Unit = {},
    onOpenEditDiff: (toolCallId: String, payload: ToolPayload.Edit) -> Unit = { _, _ -> },
    onOpenFileContent: (toolCallId: String, payload: ToolPayload, output: String) -> Unit = { _, _, _ -> },
    onOpenSwarm: (String) -> Unit = {},
    onCompact: () -> Unit = {},
    onContextDetailsOpened: () -> Unit = {},
    onFork: () -> Unit = {},
    onFilesChanged: () -> Unit = {},
    onCancelJob: (String) -> Unit = {},
    onCancelJobs: (List<String>) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onWorktreeAction: (SessionWorktree.Action) -> Unit = {},
) {
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var showPermissionPicker by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = uiState.resolvedQuestionView != null) { onCloseResolvedQuestion() }
    // MessageList owns the LazyListState and scrolls to the newest row on each bump.
    var scrollToBottomTick by remember { mutableIntStateOf(0) }
    // The server refuses a compact (40910) during a turn and during a compaction.
    val canCompact = !uiState.isWorking && !uiState.isCompacting
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = uiState.sessionLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        uiState.topBarSubtitle?.let {
                            Text(
                                text = it,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSearch) {
                        Icon(SearchIcon, contentDescription = "Search in session")
                    }
                    var menuExpanded by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Session options")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Compact session") },
                                enabled = canCompact,
                                onClick = {
                                    menuExpanded = false
                                    onCompact()
                                },
                            )
                            // Forking a running session fails server-side (40901).
                            DropdownMenuItem(
                                text = { Text("Fork session") },
                                enabled = !uiState.isWorking,
                                onClick = {
                                    menuExpanded = false
                                    onFork()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Files changed") },
                                onClick = {
                                    menuExpanded = false
                                    onFilesChanged()
                                },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                uiState.pendingApprovals.firstOrNull()?.let { approval ->
                    ApprovalCard(
                        approval = approval,
                        queueSize = uiState.pendingApprovals.size,
                        subagentName = uiState.subagentNames[approval.agentId],
                        onAllow = onAllow,
                        onAllowForSession = onAllowForSession,
                        onDeny = onDeny,
                    )
                }
                uiState.resolvedQuestionView?.let { view ->
                    val card = view.asCardModel()
                    QuestionCard(
                        question = card.question,
                        queueSize = 1,
                        step = uiState.resolvedQuestionStep,
                        selections = card.selections,
                        otherTexts = card.otherTexts,
                        isStepAnswered = true,
                        isSubmittable = false,
                        onOptionPicked = { _, _ -> },
                        onOptionToggled = { _, _ -> },
                        onOtherTextChange = { _, _ -> },
                        onNext = onResolvedQuestionNext,
                        onBack = onResolvedQuestionBack,
                        onSubmit = {},
                        onDismiss = {},
                        onMinimize = {},
                        readOnly = true,
                        note = view.note,
                        onClose = onCloseResolvedQuestion,
                    )
                }
                // Minimized, the card is reopened from its AskUserQuestion timeline row.
                if (uiState.resolvedQuestionView == null && !uiState.questionCardMinimized) {
                    uiState.pendingQuestions.firstOrNull()?.let { question ->
                        QuestionCard(
                            question = question,
                            queueSize = uiState.pendingQuestions.size,
                            subagentName = uiState.subagentNames[question.agentId],
                            step = uiState.questionStep,
                            selections = uiState.questionSelections,
                            otherTexts = uiState.questionOtherTexts,
                            isStepAnswered = uiState.isQuestionStepAnswered,
                            isSubmittable = uiState.isQuestionSubmittable,
                            onOptionPicked = onQuestionOptionPicked,
                            onOptionToggled = onQuestionOptionToggled,
                            onOtherTextChange = onQuestionOtherTextChange,
                            onNext = onQuestionNext,
                            onBack = onQuestionBack,
                            onSubmit = onSubmitQuestion,
                            onDismiss = onDismissQuestion,
                            onMinimize = onMinimizeQuestion,
                        )
                    }
                }
                uiState.worktree?.let { worktree ->
                    WorktreeSetupCard(worktree, uiState.worktreeAction, onWorktreeAction)
                }
                TodoJobsDock(
                    todos = uiState.todos,
                    jobs = uiState.jobs,
                    onOpenSubagent = onOpenSubagent,
                    onOpenJob = onOpenJob,
                    onCancelJob = onCancelJob,
                    onCancelJobs = onCancelJobs,
                )
                uiState.activityStatus?.let { status ->
                    var now by remember { mutableStateOf(Instant.now()) }
                    LaunchedEffect(Unit) {
                        while (true) {
                            delay(1_000)
                            now = Instant.now()
                        }
                    }
                    ActivityStatusLine(status, now)
                }
                ChatInputBar(
                    text = uiState.inputText,
                    isSending = uiState.isSending,
                    isWorking = uiState.isWorking,
                    steers = uiState.sendSteers,
                    attachments = uiState.attachments,
                    modelLabel = uiState.currentModelLabel,
                    modelEffort = uiState.effectiveEffort,
                    permissionMode = uiState.currentPermissionMode,
                    swarmMode = uiState.swarmMode,
                    contextUsage = uiState.contextUsage,
                    contextSummary = uiState.contextSummary,
                    compactEnabled = canCompact,
                    onCompact = onCompact,
                    onContextDetailsOpened = onContextDetailsOpened,
                    onModelClick = { showModelPicker = true },
                    onPermissionClick = { showPermissionPicker = true },
                    onSwarmModeToggle = onSwarmModeToggle,
                    onTextChange = onInputChange,
                    // Bump first so the jump rides the same recomposition as the echo.
                    onSend = { scrollToBottomTick++; onSend() },
                    onStop = onStop,
                    onAttach = onAttach,
                    onAttachmentRemoved = onAttachmentRemoved,
                )
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (uiState.isReconnecting) {
                StatusBanner("Connection lost — reconnecting…")
            }
            uiState.notice?.let { notice -> NoticeBanner(notice, onDismissNotice) }
            uiState.stepRetry?.let { retry ->
                StatusBanner(
                    "Model call failed — retrying (attempt ${retry.nextAttempt} of " +
                        "${retry.maxAttempts})" +
                        if (retry.errorMessage.isNotBlank()) ": ${retry.errorMessage}" else "",
                )
            }
            val items = uiState.items
            when {
                items.isNullOrEmpty() && uiState.error != null ->
                    ErrorState(uiState.error, onRetry)
                items == null ->
                    LoadingState()
                items.isEmpty() ->
                    EmptyState("No messages yet")
                else -> MessageList(
                    items,
                    Modifier.weight(1f),
                    onImageClick = onImageClick,
                    onOpenAttachment = onOpenAttachment,
                    loadImageBytes = loadImageBytes,
                    onOpenSubagent = onOpenSubagent,
                    onContinueSubagent = onContinueSubagent,
                    onOpenJob = onOpenJob,
                    onOpenEditDiff = onOpenEditDiff,
                    onOpenFileContent = onOpenFileContent,
                    onQuestionRowTapped = onQuestionRowTapped,
                    onOpenCompactionSummary = onOpenCompactionSummary,
                    swarmMembers = uiState.swarmMembers,
                    onOpenSwarm = onOpenSwarm,
                    isLoadingMoreHistory = uiState.isLoadingMoreHistory,
                    onHistoryTopReached = onHistoryTopReached,
                    onContinueTurn = onContinueTurn,
                    onCancelQueuedPrompt = onCancelQueuedPrompt,
                    isContinuing = uiState.isContinuing,
                    scrollToBottomTick = scrollToBottomTick,
                )
            }
        }
    }
    if (showModelPicker) {
        ModelPickerSheet(
            availableModels = uiState.availableModels,
            currentModelId = uiState.sessionModel ?: uiState.serverDefaultModel,
            serverDefaultModel = uiState.serverDefaultModel,
            supportedEfforts = uiState.supportedEfforts,
            selectedEffort = uiState.selectedEffort,
            defaultEffort = uiState.defaultEffort,
            effortDescription = uiState.activeEffortDescription,
            onModelSelected = onModelSelected,
            onEffortSelected = onEffortSelected,
            onDismiss = { showModelPicker = false },
        )
    }
    if (showPermissionPicker) {
        PermissionPickerSheet(
            current = uiState.currentPermissionMode,
            onSelected = { mode ->
                onPermissionModeSelected(mode)
                showPermissionPicker = false
            },
            onDismiss = { showPermissionPicker = false },
        )
    }
    uiState.pendingModelSwitch?.let { pending ->
        SwitchConfirmDialog(
            title = "Switch model?",
            fromLabel = pending.fromLabel,
            toLabel = pending.toLabel,
            hint = pending.hint,
            warning = pending.warning,
            onConfirm = onModelSwitchConfirmed,
            onDismiss = onModelSwitchDismissed,
        )
    }
    uiState.pendingEffortSwitch?.let { pending ->
        SwitchConfirmDialog(
            title = "Change thinking effort?",
            fromLabel = pending.fromLabel,
            toLabel = pending.toLabel,
            hint = pending.hint,
            warning = pending.warning,
            onConfirm = onEffortSwitchConfirmed,
            onDismiss = onEffortSwitchDismissed,
        )
    }
}

/** Cancel leaves every preference untouched. */
@Composable
private fun SwitchConfirmDialog(
    title: String,
    fromLabel: String,
    toLabel: String,
    hint: String?,
    warning: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text("$fromLabel → $toLabel", style = MaterialTheme.typography.bodyLarge)
                if (hint != null) {
                    Text(
                        text = hint,
                        modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (warning != null) {
                    Text(
                        text = warning,
                        modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Continue") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Preview
@Composable
private fun ChatContentPreview() {
    KimiTheme {
        ChatContent(
            uiState = ChatViewModel.UiState(
                sessionId = "session_86df049a-e22b-480e-842e-488b77c5469b",
                items = listOf(
                    ChatItem.UserMessage(
                        "msg_1",
                        "Why did the build fail? Reply **briefly**.",
                        createdAt = Instant.parse("2026-07-26T06:30:00Z"),
                    ),
                    ChatItem.AssistantMessage(
                        "msg_2",
                        "### Root cause\n\nMissing `Content-Type` header in `PostRequest`.\n\n" +
                            "- Add the header\n- Retry the call\n\n" +
                            "1. First check logs\n2. Then retry\n\n" +
                            "See [the docs](https://example.com/docs) for details.\n\n" +
                            "```\ncurl -X POST /retry\n```",
                        thinking = "Let me look at the failure output.",
                    ),
                    ChatItem.ToolGroup(
                        "tool_1",
                        listOf(
                            ChatItem.ToolActivity("tool_1", "Bash", ToolStatus.Done, preview = "curl -X POST /retry"),
                            ChatItem.ToolActivity("tool_2", "Read", ToolStatus.Done, preview = "app/build.gradle.kts"),
                        ),
                    ),
                    ChatItem.ToolGroup(
                        "tool_3",
                        listOf(
                            ChatItem.ToolActivity("tool_3", "Bash", ToolStatus.Done, preview = "./gradlew test"),
                            ChatItem.ToolActivity("tool_4", "Bash", ToolStatus.Error, preview = "./gradlew lint"),
                        ),
                    ),
                    ChatItem.CompactionDivider(
                        "msg_compact",
                        pending = false,
                        tokensBefore = 26_500,
                        tokensAfter = 386,
                        compactedCount = 12,
                        summary = "The session pinned the retry fix and verified it with the test suite.",
                    ),
                    ChatItem.CompactionFailed("msg_compact_failed", manual = true, message = "APIStatusError: 400 bad request"),
                    ChatItem.CompactionDivider(LIVE_COMPACTION_DIVIDER_ID, pending = true),
                    ChatItem.AssistantMessage("live_0", "Streaming reply…", thinking = ""),
                    ChatItem.ToolGroup(
                        "tool_5",
                        listOf(
                            ChatItem.ToolActivity("tool_5", "Read", ToolStatus.Done, preview = "docs/server-api.md"),
                            ChatItem.ToolActivity(
                                "tool_6",
                                "Bash",
                                ToolStatus.Running,
                                preview = "./gradlew assembleRelease",
                            ),
                        ),
                    ),
                ),
                isWorking = true,
                isReconnecting = true,
                inputText = "Draft message",
                contextUsage = ContextUsage(usedTokens = 205_000, maxTokens = 262_144),
                pendingApprovals = listOf(
                    ChatViewModel.PendingApproval("ap_1", "Bash", "echo hello-from-spike"),
                    ChatViewModel.PendingApproval("ap_2", "Write", "Writing /tmp/spike/notes.txt"),
                ),
                pendingQuestions = listOf(
                    PendingQuestion(
                        questionId = "tool_q1",
                        toolCallId = "tool_q1",
                        items = listOf(
                            PendingQuestion.Item(
                                id = "q_0",
                                header = "Color",
                                text = "Red or blue?",
                                options = listOf(
                                    PendingQuestion.Option("opt_0_0", "red", "warm color"),
                                    PendingQuestion.Option("opt_0_1", "blue", "cool color"),
                                ),
                                allowOther = true,
                            ),
                            PendingQuestion.Item(
                                id = "q_1",
                                header = "Mode",
                                text = "Fast or safe?",
                                options = listOf(
                                    PendingQuestion.Option("opt_1_0", "fast", "skip checks"),
                                    PendingQuestion.Option("opt_1_1", "safe", "run checks"),
                                ),
                                allowOther = false,
                            ),
                            PendingQuestion.Item(
                                id = "q_2",
                                header = "Confirm",
                                text = "Yes or no?",
                                options = listOf(
                                    PendingQuestion.Option("opt_2_0", "yes", "go ahead"),
                                    PendingQuestion.Option("opt_2_1", "no", "stop"),
                                ),
                                allowOther = false,
                            ),
                        ),
                    ),
                ),
                questionSelections = mapOf("q_0" to setOf("opt_0_1")),
                questionStep = 1,
                availableModels = listOf(
                    ServerModel("managed:kimi-code", "kimi-code/kimi-for-coding", "K2.7 Coding", 262_144),
                    ServerModel(
                        "managed:kimi-code",
                        "kimi-code/k3",
                        "K3",
                        1_048_576,
                        supportEfforts = listOf("low", "high", "max"),
                        defaultEffort = "high",
                    ),
                ),
                modelsAvailable = true,
                serverDefaultModel = "kimi-code/k3",
                sessionEffort = "low",
                sessionPermission = "yolo",
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onNavigateBack = {},
            onRetry = {},
            onInputChange = {},
            onSend = {},
            onStop = {},
            onAllow = {},
            onAllowForSession = {},
            onDeny = {},
            onQuestionOptionPicked = { _, _ -> },
            onQuestionOptionToggled = { _, _ -> },
            onQuestionOtherTextChange = { _, _ -> },
            onQuestionNext = {},
            onQuestionBack = {},
            onSubmitQuestion = {},
            onDismissQuestion = {},
            onMinimizeQuestion = {},
            onCloseResolvedQuestion = {},
            onResolvedQuestionNext = {},
            onResolvedQuestionBack = {},
            onQuestionRowTapped = { _, _, _ -> },
            onModelSelected = {},
            onEffortSelected = {},
            onPermissionModeSelected = {},
            onSwarmModeToggle = {},
            onAttach = {},
            onAttachmentRemoved = {},
            onImageClick = {},
            onOpenAttachment = {},
            loadImageBytes = { null },
            onCompact = {},
        )
    }
}
