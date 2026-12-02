package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.TaskControl
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.navigation.Swarm
import fr.louissaglio.kimi.android.ui.common.EmptyState
import javax.inject.Inject
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** No fetch: the roster comes from [SubagentStreamStore]. It holds the session's
 * connection while started, for the member stops. */
@HiltViewModel
class SwarmViewModel @Inject constructor(
    private val subagentStore: SubagentStreamStore,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val routeArgs: Swarm = savedStateHandle.toRoute()

    private val sessionId: String = routeArgs.sessionId
    private val toolCallId: String = routeArgs.toolCallId

    /** [description] is null until the call's args reach the store. [stoppingMemberIds]
     * keeps an id after a successful stop too, until the member turns terminal. */
    data class UiState(
        val sessionId: String,
        val toolCallId: String,
        val description: String? = null,
        val members: List<SubagentStreamStore.SubagentState> = emptyList(),
        val stoppingMemberIds: Set<String> = emptySet(),
    )

    sealed interface Effect {
        val message: String

        data class MemberStopFailed(override val message: String) : Effect
    }

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(UiState(sessionId = sessionId, toolCallId = toolCallId))

    init {
        viewModelScope.launch {
            subagentStore.swarmMembers(sessionId, toolCallId).collect { members ->
                uiState.update { it.copy(members = members) }
            }
        }
        viewModelScope.launch {
            subagentStore.swarmDescription(sessionId, toolCallId).collect { description ->
                uiState.update { it.copy(description = description) }
            }
        }
    }

    /** The member stops need the session's connection: it is held while started. */
    private var holdJob: CoroutineJob? = null

    fun onScreenStarted() {
        if (holdJob?.isActive == true) return
        holdJob = viewModelScope.launch {
            chatRepository.holdSession(settingsRepository.current(), sessionId)
        }
    }

    fun onScreenStopped() {
        holdJob?.cancel()
        holdJob = null
    }

    /** No optimistic status flip: the member settles when its ended task state (outcome
     * `killed`) or the call's result lands. An already-ended member replies with code 0. */
    fun onStopMember(memberId: String) {
        val member = uiState.value.members.firstOrNull { it.id == memberId } ?: return
        if (!member.stoppable || member.id in uiState.value.stoppingMemberIds) return
        val taskId = member.taskId ?: return
        uiState.update { it.copy(stoppingMemberIds = it.stoppingMemberIds + memberId) }
        viewModelScope.launch {
            chatRepository.sendTaskControl(sessionId, TaskControl.Stop, taskId)
                .onFailure { error ->
                    uiState.update { it.copy(stoppingMemberIds = it.stoppingMemberIds - memberId) }
                    _effects.send(Effect.MemberStopFailed(error.toUserMessage()))
                }
        }
    }
}

@Composable
fun SwarmScreen(
    onNavigateBack: () -> Unit,
    onOpenSubagent: (String) -> Unit = {},
    viewModel: SwarmViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect -> snackbarHostState.showSnackbar(effect.message) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onScreenStarted() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onScreenStopped() }
    SwarmContent(
        uiState,
        onNavigateBack,
        onOpenSubagent,
        onStopMember = viewModel::onStopMember,
        snackbarHostState = snackbarHostState,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwarmContent(
    uiState: SwarmViewModel.UiState,
    onNavigateBack: () -> Unit,
    onOpenSubagent: (String) -> Unit = {},
    onStopMember: (String) -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Swarm",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        uiState.description?.takeIf { it.isNotBlank() }?.let { description ->
                            Text(
                                text = description,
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
            )
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            if (uiState.members.isEmpty()) {
                EmptyState("No members known yet")
            } else {
                val progress = SwarmProgress.of(uiState.members, expectedTotal = null, toolRunning = false)
                Column(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = progress.countsLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        progress.modelLine?.let { modelLine ->
                            Text(
                                text = modelLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(uiState.members, key = { it.id }) { member ->
                            SwarmMemberRow(
                                member,
                                stopping = member.id in uiState.stoppingMemberIds,
                                onClick = { onOpenSubagent(member.id) },
                                onStop = { onStopMember(member.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A ghost member (backfilled, `not_started`) has no sub-agent page to open. */
@Composable
private fun SwarmMemberRow(
    member: SubagentStreamStore.SubagentState,
    stopping: Boolean,
    onClick: () -> Unit,
    onStop: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = !member.ghost, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SubagentStatusChip(member.status)
        Column(Modifier.weight(1f)) {
            Text(
                text = member.description.ifBlank { member.name }.ifBlank { member.id },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            member.activityLine?.let { activity ->
                Text(
                    text = activity,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (member.stoppable) {
            IconButton(
                onClick = onStop,
                enabled = !stopping,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Stop",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!member.ghost) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open sub-agent",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
