package fr.louissaglio.kimi.android.data.chat

/** The main agent's id: every session frame carries the id of the agent it is about. */
const val MAIN_AGENT_ID = "main"

/** The main agent's sub-agent-spawning tool (docs/server-api.md, Sub-agents). */
const val AGENT_TOOL_NAME = "Agent"

/** The main agent's swarm-spawning tool (docs/server-api.md, Sub-agents): one call
 * fans out N sub-agents. */
const val AGENT_SWARM_TOOL_NAME = "AgentSwarm"

/** An `Agent` call's `agent_call` display: its row titles itself "{[agentName]}
 * sub-agent", previews [prompt] and badges a [background] spawn. */
data class AgentCallDisplay(
    val agentName: String,
    val prompt: String,
    val background: Boolean,
)
