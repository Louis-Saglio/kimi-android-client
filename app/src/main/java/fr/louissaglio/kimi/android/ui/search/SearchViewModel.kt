package fr.louissaglio.kimi.android.ui.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.search.SearchHit
import fr.louissaglio.kimi.android.data.search.SearchRepository
import fr.louissaglio.kimi.android.data.settings.SettingsRepository
import fr.louissaglio.kimi.android.data.toUserMessage
import fr.louissaglio.kimi.android.navigation.Search
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The page token pins the index generation, so pages never overlap and need no dedup.
 * [DataError.SearchDisabled] is terminal: any further request would fail the same way.
 * No probe runs before the first query: the entry points stay visible and this screen
 * explains. */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val routeArgs: Search = savedStateHandle.toRoute()

    private val scopeSessionId: String? = routeArgs.sessionId

    /** [submittedQuery] is null until a search is submitted. [results] is null until its
     * first page lands (loading, or failed with [error]). [searchDisabled] wins over
     * every other field. */
    data class UiState(
        val query: String = "",
        val submittedQuery: String? = null,
        val results: List<SearchHit>? = null,
        val isLoading: Boolean = false,
        val error: String? = null,
        val hasMore: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loadMoreError: String? = null,
        val indexStale: Boolean = false,
        val scopeTitle: String? = null,
        val searchDisabled: Boolean = false,
    )

    val uiState: StateFlow<UiState>
        field = MutableStateFlow(UiState(scopeTitle = routeArgs.sessionTitle))

    private var pageToken: String? = null
    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null

    fun onQueryChange(query: String) {
        uiState.update { it.copy(query = query) }
    }

    fun onSearch() {
        if (uiState.value.searchDisabled) return
        val query = uiState.value.query.trim()
        if (query.isEmpty()) return
        search(query)
    }

    fun onRetry() {
        if (uiState.value.searchDisabled) return
        val query = uiState.value.submittedQuery ?: return
        search(query)
    }

    /** The jobs, not the state flags, are the re-entrancy guard. */
    fun onEndReached() {
        val state = uiState.value
        val query = state.submittedQuery ?: return
        if (state.searchDisabled) return
        if (state.isLoading || !state.hasMore) return
        if (searchJob?.isActive == true || loadMoreJob?.isActive == true) return
        val token = pageToken ?: return
        loadMoreJob = viewModelScope.launch {
            uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
            searchRepository.search(settingsRepository.current(), query, token, scopeSessionId)
                .onSuccess { page ->
                    pageToken = page.pageToken
                    uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            results = it.results.orEmpty() + page.items,
                            hasMore = page.hasMore,
                            indexStale = page.indexStale,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is DataError.SearchDisabled) {
                        uiState.update { it.copy(isLoadingMore = false, searchDisabled = true) }
                    } else if ((error as? DataError.Api)?.code == PAGE_TOKEN_INVALID_CODE) {
                        restartFromFirstPage(query)
                    } else {
                        uiState.update { it.copy(isLoadingMore = false, loadMoreError = error.toUserMessage()) }
                    }
                }
        }
    }

    private fun search(query: String) {
        // Cancel rather than skip: a resubmit wins, and an old page or token never
        // reaches the new query.
        searchJob?.cancel()
        loadMoreJob?.cancel()
        pageToken = null
        searchJob = viewModelScope.launch {
            uiState.update {
                it.copy(
                    submittedQuery = query,
                    results = null,
                    isLoading = true,
                    error = null,
                    hasMore = false,
                    isLoadingMore = false,
                    loadMoreError = null,
                    indexStale = false,
                )
            }
            searchRepository.search(settingsRepository.current(), query, sessionId = scopeSessionId)
                .onSuccess { page ->
                    pageToken = page.pageToken
                    uiState.update {
                        it.copy(
                            isLoading = false,
                            results = page.items,
                            hasMore = page.hasMore,
                            indexStale = page.indexStale,
                        )
                    }
                }
                .onFailure { error ->
                    uiState.update {
                        if (error is DataError.SearchDisabled) {
                            it.copy(isLoading = false, searchDisabled = true)
                        } else {
                            it.copy(isLoading = false, error = error.toUserMessage())
                        }
                    }
                }
        }
    }

    /** A rejected page token (older index generation, changed query) is the server's
     * signal to restart from page one. The loaded results stay until it replaces them. */
    private fun restartFromFirstPage(query: String) {
        pageToken = null
        loadMoreJob = viewModelScope.launch {
            searchRepository.search(settingsRepository.current(), query, sessionId = scopeSessionId)
                .onSuccess { page ->
                    pageToken = page.pageToken
                    uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            results = page.items,
                            hasMore = page.hasMore,
                            indexStale = page.indexStale,
                        )
                    }
                }
                .onFailure { error ->
                    uiState.update {
                        if (error is DataError.SearchDisabled) {
                            it.copy(isLoadingMore = false, searchDisabled = true)
                        } else {
                            it.copy(isLoadingMore = false, loadMoreError = error.toUserMessage())
                        }
                    }
                }
        }
    }

    private companion object {
        const val PAGE_TOKEN_INVALID_CODE = 40001
    }
}
