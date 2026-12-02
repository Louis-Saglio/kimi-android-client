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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.chat.AGENT_SWARM_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.Item
import fr.louissaglio.kimi.android.data.chat.MAIN_AGENT_ID
import fr.louissaglio.kimi.android.data.chat.SessionState
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.di.DefaultDispatcher
import fr.louissaglio.kimi.android.navigation.Swarm
import fr.louissaglio.kimi.android.ui.common.EmptyState
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The roster is the main agent's state: the swarm call and the members' tasks,
 * received while the page is started. Each running member's agent is observed too,
 * for its latest reply line, and let go once it ended. */
@HiltViewModel
class SwarmViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
    @DefaultDispatcher
    private val dispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val routeArgs: Swarm = savedStateHandle.toRoute()

    private val sessionId: String = routeArgs.sessionId
    private val toolCallId: String = routeArgs.toolCallId

    /** [description] is null until the call's arguments arrive. [stoppingMemberIds]
     * keeps an id after a successful stop too, until the member ends. */
    data class UiState(
        val sessionId: String,
        val toolCallId: String,
        val description: String? = null,
        val members: List<SwarmMember> = emptyList(),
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

    /** Used on [dispatcher] only. */
    private val swarmRosters = SwarmRosters()

    /** Observing the session holds its connection, which the member stops need. */
    private var sessionJob: CoroutineJob? = null

    fun onScreenStarted() {
        if (sessionJob?.isActive == true) return
        sessionJob = viewModelScope.launch {
            val settings = settingsRepository.current()
            val memberHolds = HashMap<String, CoroutineJob>()
            chatRepository.observeSession(settings, sessionId)
                .throttleLatest(ROWS_INTERVAL_MILLIS)
                .map(::roster)
                .flowOn(dispatcher)
                .collect { (description, members) ->
                    val running = members.filter { !it.ghost && it.status.isRunning }.mapTo(HashSet()) { it.agentId }
                    (memberHolds.keys - running).forEach { agentId -> memberHolds.remove(agentId)?.cancel() }
                    for (agentId in running) {
                        memberHolds.getOrPut(agentId) {
                            launch { chatRepository.holdSession(settings, sessionId, agentId) }
                        }
                    }
                    uiState.update { current ->
                        current.copy(
                            description = description ?: current.description,
                            members = members,
                            stoppingMemberIds = current.stoppingMemberIds.filterTo(HashSet()) { id ->
                                members.any { it.agentId == id && it.status.isRunning }
                            },
                        )
                    }
                }
        }
    }

    fun onScreenStopped() {
        sessionJob?.cancel()
        sessionJob = null
    }

    /** Without the call in the loaded turns, the members are the tasks it spawned. */
    private fun roster(state: SessionState): Pair<String?, List<SwarmMember>> {
        val main = state.agent(MAIN_AGENT_ID)
        val children = main.childTasks()
        val call = main.conversation?.turns?.asReversed()?.firstNotNullOfOrNull { turn ->
            turn.items.firstOrNull { it.itemId == toolCallId } as? Item.ToolCall
        } ?: Item.ToolCall(toolCallId, running = true, outcome = null, name = AGENT_SWARM_TOOL_NAME)
        val members = swarmRosters.of(call, children).map { member ->
            if (member.status != SubagentStatus.Queued && member.status != SubagentStatus.Working) return@map member
            val line = state.agents[member.agentId]?.conversation?.lastReplyLine() ?: return@map member
            member.copy(activityLine = line)
        }
        return call.descriptionArgument() to members
    }

    /** Stops the member's own agent: `task.stop` on a member's task is answered but stops
     * nothing. No optimistic status flip: the member settles when its ended task (outcome
     * `killed`) or the call's result lands. `cancelled:false` means it had already ended. */
    fun onStopMember(memberId: String) {
        val member = uiState.value.members.firstOrNull { it.agentId == memberId } ?: return
        if (!member.stoppable || member.agentId in uiState.value.stoppingMemberIds) return
        uiState.update { it.copy(stoppingMemberIds = it.stoppingMemberIds + memberId) }
        viewModelScope.launch {
            chatRepository.cancelTurn(settingsRepository.current(), sessionId, agentId = memberId)
                .onSuccess { cancelled ->
                    if (!cancelled) uiState.update { it.copy(stoppingMemberIds = it.stoppingMemberIds - memberId) }
                }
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
                        items(uiState.members, key = { it.agentId }) { member ->
                            SwarmMemberRow(
                                member,
                                stopping = member.agentId in uiState.stoppingMemberIds,
                                onClick = { onOpenSubagent(member.agentId) },
                                onStop = { onStopMember(member.agentId) },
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
    member: SwarmMember,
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
                text = member.description.ifBlank { member.agentId },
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
