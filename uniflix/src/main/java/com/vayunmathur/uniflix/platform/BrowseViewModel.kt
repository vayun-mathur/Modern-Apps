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
import kotlinx.coroutines.launch

/** Discover grid state, shared shape for the Movies and Series hubs. */
data class BrowseUiState(
    val loading: Boolean = false,
    val items: List<MediaItem> = emptyList(),
)

/** Browse View Model: a application implementation for browse view model. */
class BrowseViewModel(app: Application) : AndroidViewModel(app) {
    private val api = TmdbApi()

    var movies by mutableStateOf(BrowseUiState())
        private set
    var series by mutableStateOf(BrowseUiState())
        private set

    private var moviesJob: Job? = null
    private var seriesJob: Job? = null

    fun loadMovies() {
        moviesJob?.cancel()
        moviesJob = viewModelScope.launch {
            movies = movies.copy(loading = true)
            try {
                val items = api.discoverMovies()
                currentCoroutineContext().ensureActive()
                movies = BrowseUiState(items = items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                movies = movies.copy(loading = false)
                AppMessages.show("Movies failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }

    fun loadSeries() {
        seriesJob?.cancel()
        seriesJob = viewModelScope.launch {
            series = series.copy(loading = true)
            try {
                val items = api.discoverTv()
                currentCoroutineContext().ensureActive()
                series = BrowseUiState(items = items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                series = series.copy(loading = false)
                AppMessages.show("Series failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }
}
