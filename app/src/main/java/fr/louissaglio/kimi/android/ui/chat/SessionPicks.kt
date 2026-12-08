package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.AgentStatus
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.EffortSwitchConfig
import fr.louissaglio.kimi.android.data.chat.ProfilePick
import fr.louissaglio.kimi.android.data.chat.SessionAge
import fr.louissaglio.kimi.android.data.chat.SwitchConfirm
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** A pick is written to the session when it is made; the `agent` frame is the source of
 * truth. While a pick's write is out, the frame's value for that setting is not shown
 * (it can predate the write); a failed write shows the error, and the selector returns
 * to the value the server reported last. */
internal class SessionPicks(
    private val scope: () -> CoroutineScope,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    private val state: () -> ChatViewModel.UiState,
    private val updateState: ((ChatViewModel.UiState) -> ChatViewModel.UiState) -> Unit,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
) {

    private enum class Setting(val label: String) {
        Model("model"),
        Effort("thinking effort"),
        Permission("permission mode"),
        Swarm("swarm mode"),
    }

    /** Writes not answered yet, by setting. */
    private val writesOut = IntArray(Setting.entries.size)

    private var reported: AgentStatus? = null

    /** Null means no gate, including after a fetch failure. */
    private var modelSwitchConfirm: SwitchConfirm? = null
    private var effortSwitchConfig: EffortSwitchConfig? = null

    fun loadModels() {
        scope().launch {
            val settings = settingsRepository.current()
            // Fetched before the models, so the picker never shows while its gates are
            // still unknown.
            chatRepository.getServerConfig(settings).onSuccess { config ->
                updateState { it.copy(modelAliases = config.modelAliases) }
            }
            modelSwitchConfirm = chatRepository.getModelSwitchConfirm(settings).getOrNull()
            effortSwitchConfig = chatRepository.getEffortSwitchConfig(settings).getOrNull().also { config ->
                updateState { it.copy(effortDescriptions = config?.descriptions.orEmpty()) }
            }
            chatRepository.getModels(settings)
                .onSuccess { models ->
                    val serverDefaultModel = chatRepository.getDefaultModel(settings)
                    updateState {
                        it.copy(
                            availableModels = models,
                            modelsAvailable = true,
                            serverDefaultModel = serverDefaultModel,
                        )
                    }
                }
                .onFailure {
                    updateState { it.copy(modelsAvailable = false) }
                }
        }
    }

    fun onModelPicked(model: String) {
        val current = state()
        val currentId = current.sessionModel ?: current.serverDefaultModel
        val rule = if (current.isWorking || model == currentId) {
            null
        } else {
            modelSwitchConfirm?.firstMatch(
                upstreamModelId(currentId),
                upstreamModelId(model),
                sessionAge(),
            )
        }
        if (rule == null) {
            selectModel(model)
            return
        }
        updateState {
            it.copy(
                pendingModelSwitch = ChatViewModel.PendingSwitch(
                    target = model,
                    fromLabel = current.currentModelLabel ?: currentId ?: "Current model",
                    toLabel = current.availableModels.firstOrNull { candidate -> candidate.model == model }
                        ?.displayName?.takeIf { label -> label.isNotBlank() } ?: model,
                    hint = rule.hint,
                    warning = rule.warning,
                ),
            )
        }
    }

    fun onModelSwitchConfirmed() {
        val pending = state().pendingModelSwitch ?: return
        updateState { it.copy(pendingModelSwitch = null) }
        selectModel(pending.target)
    }

    fun onModelSwitchDismissed() {
        updateState { it.copy(pendingModelSwitch = null) }
    }

    fun onEffortPicked(effort: String) {
        val current = state()
        val currentEffort = current.effectiveEffort
        val rule = if (current.isWorking || effort == currentEffort) {
            null
        } else {
            effortSwitchConfig?.confirm?.firstMatch(currentEffort, effort, sessionAge())
        }
        if (rule == null) {
            selectEffort(effort)
            return
        }
        updateState {
            it.copy(
                pendingEffortSwitch = ChatViewModel.PendingSwitch(
                    target = effort,
                    fromLabel = currentEffort ?: "Default",
                    toLabel = effort,
                    hint = rule.hint,
                    warning = rule.warning,
                ),
            )
        }
    }

    fun onEffortSwitchConfirmed() {
        val pending = state().pendingEffortSwitch ?: return
        updateState { it.copy(pendingEffortSwitch = null) }
        selectEffort(pending.target)
    }

    fun onEffortSwitchDismissed() {
        updateState { it.copy(pendingEffortSwitch = null) }
    }

    fun onPermissionModeSelected(mode: PermissionMode) {
        write(listOf(Setting.Permission), ProfilePick.Permission(mode.wire)) { it.copy(sessionPermission = mode.wire) }
    }

    fun onSwarmModeToggled() {
        val on = !state().swarmMode
        write(listOf(Setting.Swarm), ProfilePick.Swarm(on)) { it.copy(swarmMode = on) }
    }

    /** A null model or thinking shows the server default on the chip. */
    fun onServerStatus(status: AgentStatus) {
        reported = status
        showReported()
    }

    /** A session whose model left the server's config shows the default model, and
     * runs on it from the next send: the server refuses a prompt until a model is
     * written. Call it before the send, which waits for the write. */
    fun bindDefaultIfModelMissing() {
        val default = state().serverDefaultModel ?: return
        if (reported?.missingModel != null && !isOut(Setting.Model)) selectModel(default)
    }

    private fun showReported() {
        val status = reported ?: return
        updateState {
            it.copy(
                sessionModel = if (isOut(Setting.Model)) it.sessionModel else status.model,
                sessionEffort = if (isOut(Setting.Effort)) it.sessionEffort else status.thinking,
                sessionPermission = status.permissionMode
                    ?.takeUnless { isOut(Setting.Permission) } ?: it.sessionPermission,
                swarmMode = status.swarmMode?.takeUnless { isOut(Setting.Swarm) } ?: it.swarmMode,
            )
        }
    }

    private fun selectModel(model: String) {
        val effort = effortForSwitchTo(model)
        val settings = listOfNotNull(Setting.Model, Setting.Effort.takeIf { effort != null })
        write(settings, ProfilePick.Model(model, effort)) {
            it.copy(sessionModel = model, sessionEffort = effort ?: it.sessionEffort)
        }
    }

    /** The server keeps the session's thinking across a model switch, even one the new
     * model does not list (`off` included), while the chip shows the model's default
     * effort for it. So a switch to a model whose efforts do not include the session's
     * writes the model's default effort with it; a listed effort is kept. Null writes the
     * model alone. */
    private fun effortForSwitchTo(model: String): String? {
        val current = state()
        val target = current.availableModels.firstOrNull { it.model == model } ?: return null
        val efforts = target.supportEfforts.orEmpty()
        if (efforts.isEmpty() || current.sessionEffort in efforts) return null
        return target.defaultEffort
    }

    private fun selectEffort(effort: String) {
        write(listOf(Setting.Effort), ProfilePick.Effort(effort)) { it.copy(sessionEffort = effort) }
    }

    /** Undispatched, the write is queued before this returns, ahead of any later send.
     * [settings] are the ones the write changes; the first one names it in an error. */
    private fun write(settings: List<Setting>, pick: ProfilePick, show: (ChatViewModel.UiState) -> ChatViewModel.UiState) {
        settings.forEach { writesOut[it.ordinal]++ }
        updateState(show)
        scope().launch(start = CoroutineStart.UNDISPATCHED) {
            val result = chatRepository.writePick(sessionId, pick, settingsRepository::current)
            settings.forEach { writesOut[it.ordinal]-- }
            result.onFailure { error ->
                sendEffect(ChatViewModel.Effect.PickFailed("Could not change the ${settings.first().label}: ${error.toUserMessage()}"))
            }
            // A success keeps the pick shown: its frame may still be on its way. A failure
            // shows the frame's values, except for settings another write still changes.
            if (result.isFailure) showReported()
        }
    }

    private fun isOut(setting: Setting): Boolean = writesOut[setting.ordinal] > 0

    /** The gate only runs while idle, so no optimistic echo is pending here. */
    private fun sessionAge(): SessionAge =
        if (state().items.orEmpty().any { it is ChatItem.UserMessage }) SessionAge.Old else SessionAge.New

    /** Null for an unknown alias, which leaves the switch ungated. */
    private fun upstreamModelId(alias: String?): String? =
        alias?.let { state().modelAliases[it] }
}
