package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.EffortSwitchConfig
import fr.louissaglio.kimi.android.data.chat.SessionAge
import fr.louissaglio.kimi.android.data.chat.SwitchConfirm
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The session's model, thinking effort, permission mode and swarm chip (the
 * [QuestionWizard] collaborator pattern): the picker's data, the user's picks and the
 * server's reports of the same four values. A logic holder, not a second state source:
 * [ChatViewModel.UiState] stays the single state holder.
 *
 * A pick is stored at once but only reaches the server with the next prompt. Until
 * that send succeeds, the server's reports (the `agent` frame) still describe the
 * previous prompt and must not overwrite the pick: one pending flag per value covers
 * that window, and [onPromptSent] clears them.
 */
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

    /** The seed sync additionally checks the store itself (see [onServerPermission])
     * because the server always reports a mode — unlike the model binding, a fresh
     * session's report would otherwise clobber an unsent pick after a recreation. */
    private var pendingPermissionPick = false

    /** In memory only (ticket 174) — a recreated ViewModel re-seeds from the
     * subscribe's `agent` frame, which mirrors the server. */
    private var pendingSwarmPick = false

    /** The cloud switch policies fetched with the model data (tickets 167/170); null
     * means no gate — an unregistered name, an absent/disabled config, or a fetch or
     * decode failure. */
    private var modelSwitchConfirm: SwitchConfirm? = null
    private var effortSwitchConfig: EffortSwitchConfig? = null

    /**
     * Loads the model picker's data (ticket 031): the server's model list, its default,
     * and this session's stored choice. Cached in the repository after the first chat
     * open. A failed models fetch hides the chip and changes nothing else: sending is
     * never blocked by this feature.
     */
    fun loadModels() {
        scope().launch {
            val settings = settingsRepository.current()
            // The cloud switch policies (tickets 167/170) are fetched FIRST, so the
            // model sheet never shows a picker whose gates are still unknown — once
            // modelsAvailable flips, the rules and aliases are in place too. Failures
            // and null configs all mean "no gate": selection stays immediate, exactly
            // like a server without the feature.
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
                            sessionModel = it.sessionModel ?: storedModel,
                            sessionEffort = it.sessionEffort ?: storedEffort,
                        )
                    }
                }
                .onFailure {
                    updateState { it.copy(modelsAvailable = false) }
                }
        }
    }

    /** Shows the stored permission pick (ticket 141) on every start: it displays even
     * before the subscribe's `agent` frame lands, and that frame's report then leaves
     * it in place (see [onServerPermission]) — [pendingPermissionPick] is per-instance,
     * the store is the record that survives recreation. */
    fun seedStoredPermission() {
        scope().launch {
            val stored = chatRepository.getSessionPermission(sessionId)
            if (stored != null) updateState { it.copy(sessionPermission = stored) }
        }
    }

    /**
     * The picker's model intent: commits immediately unless the cloud's
     * `model_switch_confirm` policy gates this switch (ticket 167) — a different
     * model, an idle chat, known aliases on both sides, and a matching enabled rule.
     * A gate only raises the confirmation dialog; [onModelSwitchConfirmed] is the
     * commit, [onModelSwitchDismissed] leaves every preference untouched.
     */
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

    /** The effort picker's intent (ticket 170): same gate shape as [onModelPicked],
     * over `effort_switch_confirm`'s rules and effort values. */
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

    /** Persists the picked permission mode for this session (ticket 141); subsequent
     * prompts carry the `permission_mode` stamp. */
    fun onPermissionModeSelected(mode: PermissionMode) {
        pendingPermissionPick = true
        updateState { it.copy(sessionPermission = mode.wire) }
        scope().launch { chatRepository.setSessionPermission(sessionId, mode.wire) }
    }

    /** Flips the composer's swarm chip (ticket 174). Nothing is written here: the
     * next prompt carries the new value as `swarm_mode` (no profile call). */
    fun onSwarmModeToggled() {
        pendingSwarmPick = true
        updateState { it.copy(swarmMode = !it.swarmMode) }
    }

    /** A prompt carrying the picks was accepted: the server bound the session to the
     * sent model, effort and permission mode, so its reports describe the picks from
     * here on. Same for swarm mode — unless the chip was toggled again while the POST
     * was in flight: that newer pick ([sentSwarmMode] differs from the chip) is still
     * unsent. */
    fun onPromptSent(sentSwarmMode: Boolean) {
        pendingModelPick = false
        pendingEffortPick = false
        pendingPermissionPick = false
        if (state().swarmMode == sentSwarmMode) pendingSwarmPick = false
    }

    /**
     * The server owns the session's model/effort binding (ticket 107): what the `agent`
     * frame reports (ticket 177) is written through to the per-session store, so the
     * chip and the send path (both store-fed) follow bindings made from any client.
     * Null reports mean the server said nothing (fresh session) and never clobber; a
     * local pick awaiting its first prompt wins over a report.
     */
    fun onServerModel(model: String?, effort: String?) {
        if (model != null && !pendingModelPick) {
            updateState { it.copy(sessionModel = model) }
            scope().launch { chatRepository.setSessionModel(sessionId, model) }
        }
        if (effort != null && !pendingEffortPick) {
            updateState { it.copy(sessionEffort = effort) }
            scope().launch { chatRepository.setSessionEffort(sessionId, effort) }
        }
    }

    /**
     * The server's permission mode (ticket 141; the `agent` frame's `permission_mode`
     * since 177): the report feeds the chip but is NEVER written through to the
     * per-session store — unlike the model binding the server always reports a mode (a
     * fresh session reads the server default), and a stored value stamps
     * `permission_mode` on every prompt, so write-through would turn "follow the
     * server" sessions into stamped ones and pin the first value ever seen. A local
     * pick wins over the report: [pendingPermissionPick] covers the in-flight window,
     * the store read the recreation case, where the in-memory flag was lost. The pick
     * is sticky by design — per-prompt stamping re-asserts it on every send (the
     * session-profile endpoint stays unused, see ticket 141).
     */
    suspend fun onServerPermission(permission: String?) {
        val storedPick = chatRepository.getSessionPermission(sessionId)
        if (permission != null && !pendingPermissionPick && storedPick == null) {
            updateState { it.copy(sessionPermission = permission) }
        }
    }

    /** The `agent` frame's `swarm_mode` (ticket 174): the first frame seeds the chip,
     * later ones follow the server — the change a sent prompt applied or a profile
     * write from another client. An unsent local toggle wins. */
    fun onServerSwarmMode(swarmMode: Boolean) {
        if (!pendingSwarmPick) updateState { it.copy(swarmMode = swarmMode) }
    }

    /** Persists the picked model for this session; subsequent prompts carry it. */
    private fun selectModel(model: String) {
        pendingModelPick = true
        updateState { it.copy(sessionModel = model) }
        scope().launch { chatRepository.setSessionModel(sessionId, model) }
    }

    /** Persists the picked effort for this session; subsequent prompts carry it. */
    private fun selectEffort(effort: String) {
        pendingEffortPick = true
        updateState { it.copy(sessionEffort = effort) }
        scope().launch { chatRepository.setSessionEffort(sessionId, effort) }
    }

    /** Upstream `old` once the conversation has at least one real user turn, `new`
     * otherwise — the client-config rules' session typing (tickets 167/170). The
     * gate only runs while idle, so an optimistic echo cannot be pending here. */
    private fun sessionAge(): SessionAge =
        if (state().items.orEmpty().any { it is ChatItem.UserMessage }) SessionAge.Old else SessionAge.New

    /** The upstream id a picker alias resolves to (ticket 167); unknown aliases mean
     * the switch cannot be matched and therefore stays immediate. */
    private fun upstreamModelId(alias: String?): String? =
        alias?.let { state().modelAliases[it] }
}
