package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.louissaglio.kimi.android.data.chat.BashTimeout
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import fr.louissaglio.kimi.android.data.chat.bashCommandOf
import fr.louissaglio.kimi.android.data.chat.bashDescriptionOf
import fr.louissaglio.kimi.android.ui.common.EmptyState
import fr.louissaglio.kimi.android.ui.common.ErrorState
import fr.louissaglio.kimi.android.ui.common.LoadingState
import fr.louissaglio.kimi.android.ui.theme.warningColor

/** Read-only: a sub-agent cannot be talked to; its questions and approvals stay in the
 * main chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubagentScreen(
    onNavigateBack: () -> Unit,
    onOpenSubagent: (String) -> Unit = {},
    onNavigateToJob: (
        sessionId: String,
        taskId: String,
        budgetSeconds: Int?,
        budgetIsDefault: Boolean,
        timedOut: Boolean,
        description: String?,
        command: String?,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
    onNavigateToEditDiff: (toolCallId: String, payload: ToolPayload.Edit) -> Unit = { _, _ -> },
    onNavigateToFileContent: (toolCallId: String, payload: ToolPayload, output: String) -> Unit = { _, _, _ -> },
    /** Called with the composer prefill; the page has no composer, so the nav host
     * pops back to the chat. */
    onContinueWithResume: (String) -> Unit = {},
    onOpenCompactionSummary: (ChatItem.CompactionDivider) -> Unit = {},
    viewModel: SubagentViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onScreenStarted() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onScreenStopped() }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect -> snackbarHostState.showSnackbar(effect.message) }
    }
    // The call input is the only place the server gives a task's timeout.
    val sessionId = uiState.sessionId
    val timelineItems = uiState.items
    val jobs = uiState.jobs
    val onOpenJob = remember(onNavigateToJob, sessionId, timelineItems, jobs) {
        { taskId: String ->
            val row = timelineItems.orEmpty().filterIsInstance<ChatItem.ToolGroup>()
                .flatMap { it.tools }
                .firstOrNull { it.bashTaskId == taskId }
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
    // Stable references: fresh lambdas would defeat lazy-item skipping.
    val fullScreenImageState = remember { mutableStateOf<ChatMessage.Part.Image?>(null) }
    var fullScreenImage by fullScreenImageState
    val onImageClick = remember { { image: ChatMessage.Part.Image -> fullScreenImageState.value = image } }
    val loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray? =
        remember(viewModel) { viewModel::imageBytes }
    SubagentContent(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onOpenSubagent = onOpenSubagent,
        onOpenJob = onOpenJob,
        onOpenEditDiff = onNavigateToEditDiff,
        onOpenFileContent = onNavigateToFileContent,
        onContinueWithResume = onContinueWithResume,
        onOpenCompactionSummary = onOpenCompactionSummary,
        onDetachToBackground = viewModel::onDetachToBackground,
        onRetry = viewModel::onRetry,
        onHistoryTopReached = viewModel::onHistoryTopReached,
        snackbarHostState = snackbarHostState,
        onImageClick = onImageClick,
        loadImageBytes = loadImageBytes,
    )
    fullScreenImage?.let { image ->
        FullScreenImageViewer(
            image = image,
            loadImageBytes = loadImageBytes,
            onDismiss = { fullScreenImage = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubagentContent(
    uiState: SubagentViewModel.UiState,
    onNavigateBack: () -> Unit,
    onOpenSubagent: (String) -> Unit = {},
    onOpenJob: (String) -> Unit = {},
    onOpenEditDiff: (toolCallId: String, payload: ToolPayload.Edit) -> Unit = { _, _ -> },
    onOpenFileContent: (toolCallId: String, payload: ToolPayload, output: String) -> Unit = { _, _, _ -> },
    onContinueWithResume: (String) -> Unit = {},
    onOpenCompactionSummary: (ChatItem.CompactionDivider) -> Unit = {},
    onDetachToBackground: () -> Unit = {},
    onRetry: () -> Unit = {},
    onHistoryTopReached: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onImageClick: (ChatMessage.Part.Image) -> Unit = {},
    loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray? = { null },
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = uiState.description?.ifBlank { null } ?: uiState.subagentId,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        listOfNotNull(
                            uiState.name?.takeIf { it.isNotBlank() },
                            "Background".takeIf { uiState.runInBackground },
                        ).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { subtitle ->
                            Text(
                                text = subtitle,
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
                    uiState.status?.let { status ->
                        SubagentStatusChip(status, Modifier.padding(end = 12.dp))
                    }
                    // The only place the detach action is offered, for plain agents
                    // and swarm members alike.
                    if (uiState.detachable) {
                        var menuExpanded by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Sub-agent options")
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("To background") },
                                    enabled = !uiState.detaching,
                                    onClick = {
                                        menuExpanded = false
                                        onDetachToBackground()
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column {
                if (uiState.hasNextStep) {
                    AgentNextStepSection(
                        nextStep = uiState.nextStep,
                        resumeHint = uiState.resumeHint,
                        prefill = uiState.resumePrefill,
                        onContinue = onContinueWithResume,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                // No cancel: the sub-agent's own task controls are not wired.
                TodoJobsDock(
                    todos = uiState.todos,
                    jobs = uiState.jobs,
                    onOpenSubagent = onOpenSubagent,
                    onOpenJob = onOpenJob,
                )
            }
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            val error = uiState.error
            val items = uiState.items
            when {
                error != null && items.isNullOrEmpty() -> ErrorState(error, onRetry = onRetry)
                items == null -> LoadingState()
                items.isEmpty() -> EmptyState("No activity yet")
                else -> MessageList(
                    items,
                    onOpenSubagent = onOpenSubagent,
                    onOpenJob = onOpenJob,
                    onOpenEditDiff = onOpenEditDiff,
                    onOpenFileContent = onOpenFileContent,
                    onContinueSubagent = onContinueWithResume,
                    onOpenCompactionSummary = onOpenCompactionSummary,
                    onImageClick = onImageClick,
                    loadImageBytes = loadImageBytes,
                    isLoadingMoreHistory = uiState.isLoadingMoreHistory,
                    onHistoryTopReached = onHistoryTopReached,
                )
            }
        }
    }
}

/** Suspended means a provider rate limit with the run requeued, so it reads as a
 * warning, not an error. */
@Composable
internal fun SubagentStatusChip(status: SubagentStatus, modifier: Modifier = Modifier, label: String? = null) {
    val (text, color) = when (status) {
        SubagentStatus.Queued -> (label ?: "Queued") to MaterialTheme.colorScheme.surfaceVariant
        SubagentStatus.Working -> (label ?: "Working") to MaterialTheme.colorScheme.primaryContainer
        SubagentStatus.Suspended -> (label ?: "Suspended") to MaterialTheme.colorScheme.surfaceVariant
        SubagentStatus.Completed -> (label ?: "Completed") to MaterialTheme.colorScheme.secondaryContainer
        SubagentStatus.Failed -> (label ?: "Failed") to MaterialTheme.colorScheme.errorContainer
        SubagentStatus.Cancelled -> (label ?: "Cancelled") to MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(color = color, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (status == SubagentStatus.Cancelled) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = when (status) {
                    SubagentStatus.Suspended -> MaterialTheme.warningColor
                    SubagentStatus.Cancelled -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> Color.Unspecified
                },
            )
        }
    }
}
