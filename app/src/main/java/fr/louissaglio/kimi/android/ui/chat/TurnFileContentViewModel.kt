package fr.louissaglio.kimi.android.ui.chat

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.FileContent
import fr.louissaglio.kimi.android.data.chat.FilePhase
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.navigation.TurnFileContent
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Both sides are fetched on open so the toggle never waits on the network. The data is
 * committed history: never polled. */
@HiltViewModel
class TurnFileContentViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val routeArgs: TurnFileContent = savedStateHandle.toRoute()

    private val sessionId: String = routeArgs.sessionId
    val turnNumber: Int = routeArgs.turnNumber
    val path: String = routeArgs.path

    enum class Tab(val label: String, val phase: FilePhase) {
        Before("Before", FilePhase.Start),
        After("After", FilePhase.End),
    }

    /** Once [resolved], a null [snapshot] means the file did not exist at that phase. */
    data class Side(
        val resolved: Boolean = false,
        val snapshot: FileContent? = null,
        val error: String? = null,
    )

    data class UiState(
        val path: String,
        val tab: Tab = Tab.After,
        val before: Side = Side(),
        val after: Side = Side(),
    )

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(UiState(path))

    init {
        fetch(Tab.Before)
        fetch(Tab.After)
    }

    fun onTabSelected(tab: Tab) {
        uiState.update { it.copy(tab = tab) }
    }

    fun onRetry(tab: Tab) {
        updateSide(tab) { Side() }
        fetch(tab)
    }

    private fun fetch(tab: Tab) {
        viewModelScope.launch {
            chatRepository.getFileContent(settingsRepository.current(), sessionId, turnNumber, path, tab.phase)
                .onSuccess { snapshot ->
                    Log.d(TAG, "${tab.phase.wire} snapshot of $path at turn $turnNumber: version ${snapshot?.version}")
                    updateSide(tab) { it.copy(resolved = true, snapshot = snapshot, error = null) }
                }
                .onFailure { error ->
                    updateSide(tab) { it.copy(resolved = true, error = error.toUserMessage()) }
                }
        }
    }

    private fun updateSide(tab: Tab, transform: (Side) -> Side) {
        uiState.update {
            when (tab) {
                Tab.Before -> it.copy(before = transform(it.before))
                Tab.After -> it.copy(after = transform(it.after))
            }
        }
    }

    private companion object {
        const val TAG = "TurnFileContent"
    }
}
