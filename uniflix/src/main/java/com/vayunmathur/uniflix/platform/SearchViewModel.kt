package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.data.TmdbApi
import com.vayunmathur.uniflix.domain.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val TAG = "SearchViewModel"

/** Multi-search state with a short debounce. */
data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<MediaItem> = emptyList(),
    val loadingMore: Boolean = false,
    val page: Int = 1,
    val totalPages: Int = 1,
) {
    /** True when another page can be loaded. */
    val hasMore: Boolean get() = page < totalPages
}

/** Search View Model: a application implementation for search view model. */
class SearchViewModel(app: Application) : AndroidViewModel(app) {

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 400L
    }
    private val api = TmdbApi()
    private var searchJob: Job? = null

    var state by mutableStateOf(SearchUiState())
        private set

    fun onQueryChange(value: String) {
        state = state.copy(query = value)
        searchJob?.cancel()
        if (value.isBlank()) {
            state = state.copy(results = emptyList(), loading = false, loadingMore = false, page = 1, totalPages = 1)
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            state = state.copy(loading = true)
            try {
                val result = api.searchPage(value, 1)
                currentCoroutineContext().ensureActive()
                state = state.copy(
                    loading = false,
                    results = dedupeMedia(result.items),
                    page = result.page,
                    totalPages = result.totalPages,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                state = state.copy(loading = false)
                Log.error(TAG, "Search failed: ${e.message}", e)
                AppMessages.show("Search failed: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }

    fun loadMore() {
        val current = state
        val canLoadMore = current.query.isNotBlank() && current.hasMore && !current.loading && !current.loadingMore
        if (!canLoadMore) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            state = state.copy(loadingMore = true)
            try {
                val result = api.searchPage(current.query, current.page + 1)
                currentCoroutineContext().ensureActive()
                // The query may have changed while this page was in flight.
                if (state.query != current.query) return@launch
                state = state.copy(
                    loadingMore = false,
                    results = dedupeMedia(state.results + result.items),
                    page = result.page,
                    totalPages = result.totalPages,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                state = state.copy(loadingMore = false)
                Log.error(TAG, "Search pagination failed: ${e.message}", e)
                AppMessages.show("Search failed: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }
}
