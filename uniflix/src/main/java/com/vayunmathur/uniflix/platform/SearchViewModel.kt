package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.data.TmdbApi
import com.vayunmathur.uniflix.domain.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Multi-search state with a short debounce. */
data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<MediaItem> = emptyList(),
)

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
            state = state.copy(results = emptyList(), loading = false)
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            state = state.copy(loading = true)
            try {
                val results = api.search(value)
                currentCoroutineContext().ensureActive()
                state = state.copy(loading = false, results = results)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = state.copy(loading = false)
                AppMessages.show("Search failed: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }
}
