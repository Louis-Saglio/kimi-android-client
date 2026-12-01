package fr.louissaglio.kimi.android.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.sessions.ArchivedSession
import fr.louissaglio.kimi.android.data.sessions.SessionsRepository
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** No socket and no disk cache: restore pushes no WebSocket event, so only
 * pull-to-refresh heals this list. */
@HiltViewModel
class ArchivedSessionsViewModel @Inject constructor(
    private val sessionsRepository: SessionsRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    /** [sessions] is null until the first successful load; [error] is set only while
     * it is null. */
    data class UiState(
        val isLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val sessions: List<ArchivedSession>? = null,
        val error: String? = null,
        val hasMore: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loadMoreError: String? = null,
    )

    sealed interface Effect {
        data class RefreshFailed(val message: String) : Effect

        data object SessionRestored : Effect

        data class RestoreFailed(val message: String) : Effect
    }

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(UiState())

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        reload()
    }

    fun onRetry() = reload()

    fun onPullToRefresh() = reload()

    fun onEndReached() {
        val state = uiState.value
        if (state.isLoading || state.isRefreshing || !state.hasMore) return
        if (loadJob?.isActive == true || loadMoreJob?.isActive == true) return
        val beforeId = state.sessions?.lastOrNull()?.id ?: return
        loadMoreJob = viewModelScope.launch {
            uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
            sessionsRepository.listArchivedSessions(settingsRepository.current(), beforeId = beforeId)
                .onSuccess { page ->
                    uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            sessions = (it.sessions.orEmpty() + page.items).distinctBy(ArchivedSession::id),
                            hasMore = page.hasMore,
                        )
                    }
                }
                .onFailure { error ->
                    uiState.update { it.copy(isLoadingMore = false, loadMoreError = error.toUserMessage()) }
                }
        }
    }

    fun onRestoreSession(sessionId: String) {
        viewModelScope.launch {
            sessionsRepository.restoreSession(settingsRepository.current(), sessionId)
                .onSuccess {
                    // A page landing after the removal would resurrect the row.
                    loadJob?.cancel()
                    loadMoreJob?.cancel()
                    uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            loadMoreError = null,
                            sessions = state.sessions?.filterNot { it.id == sessionId },
                        )
                    }
                    _effects.send(Effect.SessionRestored)
                }
                .onFailure { error ->
                    _effects.send(Effect.RestoreFailed(error.toUserMessage()))
                }
        }
    }

    private fun reload() {
        // Cancel rather than skip, so a pull-to-refresh mid-load still completes.
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadJob = viewModelScope.launch {
            val hadContent = uiState.value.sessions != null
            uiState.update {
                it.copy(
                    isLoading = !hadContent,
                    isRefreshing = hadContent,
                    error = null,
                    isLoadingMore = false,
                    loadMoreError = null,
                )
            }
            sessionsRepository.listArchivedSessions(settingsRepository.current())
                .onSuccess { page ->
                    uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            sessions = page.items,
                            hasMore = page.hasMore,
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    val message = error.toUserMessage()
                    if (hadContent) {
                        uiState.update { it.copy(isLoading = false, isRefreshing = false) }
                        _effects.send(Effect.RefreshFailed(message))
                    } else {
                        uiState.update { it.copy(isLoading = false, isRefreshing = false, error = message) }
                    }
                }
        }
    }
}
