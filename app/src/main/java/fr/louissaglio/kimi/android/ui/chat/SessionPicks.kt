package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.EffortSwitchConfig
import fr.louissaglio.kimi.android.data.chat.SessionAge
import fr.louissaglio.kimi.android.data.chat.SwitchConfirm
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A pick reaches the server only with the next prompt; until that send succeeds, the
 * `agent` frame still describes the previous prompt and must not overwrite the pick. */
internal class SessionPicks(
    private val scope: () -> CoroutineScope,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val sessionId: String,
    private val state: () -> ChatViewModel.UiState,
    private val updateState: ((ChatViewModel.UiState) -> ChatViewModel.UiState) -> Unit,
) {

    private var pendingModelPick = false
    private var pendingEffortPick = false

    private var pendingPermissionPick = false

    /** Not persisted: after a recreation the `agent` frame mirrors the server. */
    private var pendingSwarmPick = false

    /** A store read that started before the data layer cleared this alias may still
     * return it. */
    private var removedModel: String? = null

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
                    val storedModel = chatRepository.getSessionModel(sessionId)
                    val storedEffort = chatRepository.getSessionEffort(sessionId)
                    updateState {
                        it.copy(
                            availableModels = models,
                            modelsAvailable = true,
                            serverDefaultModel = serverDefaultModel,
                            // A server sync may have landed while the models fetch was
                            // in flight; its value is newer than this store read.
                            sessionModel = it.sessionModel ?: storedModel?.takeIf { stored -> stored != removedModel },
                            sessionEffort = it.sessionEffort ?: storedEffort,
                        )
                    }
                }
                .onFailure {
                    updateState { it.copy(modelsAvailable = false) }
                }
        }
    }

    fun seedStoredPermission() {
        scope().launch {
            val stored = chatRepository.getSessionPermission(sessionId)
            if (stored != null) updateState { it.copy(sessionPermission = stored) }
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
        pendingPermissionPick = true
        updateState { it.copy(sessionPermission = mode.wire) }
        chatRepository.setSessionPermission(sessionId, mode.wire)
    }

    /** Nothing is persisted: the next prompt carries the value as `swarm_mode`. */
    fun onSwarmModeToggled() {
        pendingSwarmPick = true
        updateState { it.copy(swarmMode = !it.swarmMode) }
    }

    /** A swarm toggle made while the prompt POST was in flight is still unsent. */
    fun onPromptSent(sentSwarmMode: Boolean) {
        pendingModelPick = false
        pendingEffortPick = false
        pendingPermissionPick = false
        if (state().swarmMode == sentSwarmMode) pendingSwarmPick = false
    }

    /** Written through to the store so bindings made from any client reach the send
     * path. Null means the server said nothing (fresh session). The stored marks keep a
     * pick made in an earlier visit of the chat; the in-memory flags one made while the
     * marks were read. */
    suspend fun onServerModel(model: String?, effort: String?) {
        val unsent = chatRepository.getUnsentPicks(sessionId)
        if (model != null && !pendingModelPick && !unsent.model) {
            updateState { it.copy(sessionModel = model) }
            chatRepository.setSessionModel(sessionId, model)
        }
        if (effort != null && !pendingEffortPick && !unsent.effort) {
            updateState { it.copy(sessionEffort = effort) }
            chatRepository.setSessionEffort(sessionId, effort)
        }
    }

    /** The data layer has already dropped the stored [model]; the chip falls back to
     * the server default. */
    fun onModelRemoved(model: String) {
        removedModel = model
        if (state().sessionModel != model) return
        pendingModelPick = false
        updateState { it.copy(sessionModel = null) }
    }

    /** Never written through: the server always reports a mode, and a stored mode is
     * stamped on every prompt, so it would pin the first value seen. The store read
     * keeps a pick made before a recreation. */
    suspend fun onServerPermission(permission: String?) {
        val storedPick = chatRepository.getSessionPermission(sessionId)
        if (permission != null && !pendingPermissionPick && storedPick == null) {
            updateState { it.copy(sessionPermission = permission) }
        }
    }

    fun onServerSwarmMode(swarmMode: Boolean) {
        if (!pendingSwarmPick) updateState { it.copy(swarmMode = swarmMode) }
    }

    private fun selectModel(model: String) {
        pendingModelPick = true
        removedModel = null
        updateState { it.copy(sessionModel = model) }
        chatRepository.pickSessionModel(sessionId, model)
    }

    private fun selectEffort(effort: String) {
        pendingEffortPick = true
        updateState { it.copy(sessionEffort = effort) }
        chatRepository.pickSessionEffort(sessionId, effort)
    }

    /** The gate only runs while idle, so no optimistic echo is pending here. */
    private fun sessionAge(): SessionAge =
        if (state().items.orEmpty().any { it is ChatItem.UserMessage }) SessionAge.Old else SessionAge.New

    /** Null for an unknown alias, which leaves the switch ungated. */
    private fun upstreamModelId(alias: String?): String? =
        alias?.let { state().modelAliases[it] }
}
