package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.json.JsonObject

/** The main agent's id: every session frame carries the id of the agent it is about. */
const val MAIN_AGENT_ID = "main"

/** The main agent's sub-agent-spawning tool (docs/server-api.md, Sub-agents). */
const val AGENT_TOOL_NAME = "Agent"

/** The main agent's swarm-spawning tool (docs/server-api.md, Sub-agents): one call
 * fans out N sub-agents. */
const val AGENT_SWARM_TOOL_NAME = "AgentSwarm"

/** The managed Kimi provider's name in the model catalog: the only provider whose
 * effort descriptions the client config supplies. */
const val MANAGED_KIMI_PROVIDER = "managed:kimi-code"

/** A [SessionEvent] about one agent. */
interface AgentScopedEvent {
    val agentId: String
}

/** An `Agent` call's `agent_call` display: its row titles itself "{[agentName]}
 * sub-agent", previews [prompt] and badges a [background] spawn. */
data class AgentCallDisplay(
    val agentName: String,
    val prompt: String,
    val background: Boolean,
)

/** The events the sub-agent page's stream store and timeline are built on. The
 * session socket keeps a [SessionState] instead and produces none of them. */
sealed interface SessionEvent {
    data class PromptUpdated(
        val promptId: String,
        val status: PromptStatus,
        val queueLength: Int = 0,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class TranscriptStale(override val agentId: String = MAIN_AGENT_ID) : SessionEvent, AgentScopedEvent

    data class TurnStarted(override val agentId: String = MAIN_AGENT_ID) : SessionEvent, AgentScopedEvent

    data class TurnEnded(
        val reason: String,
        override val agentId: String = MAIN_AGENT_ID,
        val interruptReason: String? = null,
        val errorMessage: String? = null,
    ) : SessionEvent, AgentScopedEvent

    data class AssistantDelta(val delta: String, override val agentId: String = MAIN_AGENT_ID) : SessionEvent, AgentScopedEvent
    data class ThinkingDelta(val delta: String, override val agentId: String = MAIN_AGENT_ID) : SessionEvent, AgentScopedEvent

    data class ToolCallStarted(
        val toolCallId: String,
        val name: String,
        val preview: String = "",
        val input: String = "",
        val args: JsonObject? = null,
        override val agentId: String = MAIN_AGENT_ID,
        val agentCall: AgentCallDisplay? = null,
    ) : SessionEvent, AgentScopedEvent

    data class ToolCallResult(
        val toolCallId: String,
        val isError: Boolean,
        val output: String = "",
        override val agentId: String = MAIN_AGENT_ID,
        val media: List<ToolMedia> = emptyList(),
    ) : SessionEvent, AgentScopedEvent

    data class ContextSpliced(
        val messages: List<ChatMessage>,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class ContextUsageUpdated(
        val contextUsage: ContextUsage,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class SessionModelUpdated(
        val model: String?,
        val thinkingEffort: String?,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class SessionPermissionUpdated(
        val permission: String,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class SessionSwarmModeUpdated(
        val swarmMode: Boolean,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class AgentBusyUpdated(
        val running: Boolean,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class TodoUpdated(
        val items: List<Todo>,
        override val agentId: String = MAIN_AGENT_ID,
    ) : SessionEvent, AgentScopedEvent

    data class TaskListed(val tasks: List<TaskState>, override val agentId: String = MAIN_AGENT_ID) :
        SessionEvent, AgentScopedEvent

    data class TaskUpdated(val task: TaskState, override val agentId: String = MAIN_AGENT_ID) :
        SessionEvent, AgentScopedEvent
}

/** A transcript prompt entity's status. */
enum class PromptStatus { Running, Queued, Completed, Aborted, Blocked, Failed }
