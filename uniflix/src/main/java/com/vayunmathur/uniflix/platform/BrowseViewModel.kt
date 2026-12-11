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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val TAG = "BrowseViewModel"

/** Discover grid state, shared shape for the Movies and Series hubs. */
data class BrowseUiState(
    val loading: Boolean = false,
    val hasLoaded: Boolean = false,
    val items: List<MediaItem> = emptyList(),
    val loadingMore: Boolean = false,
    val page: Int = 1,
    val totalPages: Int = 1,
) {
    /** True when another page can be loaded. */
    val hasMore: Boolean get() = page < totalPages
}

/** Dedupe by catalog identity, keeping the first occurrence. */
internal fun dedupeMedia(items: List<MediaItem>): List<MediaItem> =
    items.distinctBy { it.mediaType to it.tmdbId }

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
            movies = movies.copy(loading = true, loadingMore = false)
            try {
                val result = api.discoverMoviesPage(1)
                currentCoroutineContext().ensureActive()
                movies = BrowseUiState(
                    hasLoaded = true,
                    items = dedupeMedia(result.items),
                    page = result.page,
                    totalPages = result.totalPages,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                movies = movies.copy(loading = false, hasLoaded = true)
                Log.error(TAG, "Movies failed to load: ${e.message}", e)
                AppMessages.show("Movies failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }

    fun loadMoreMovies() {
        val current = movies
        if (current.loading || current.loadingMore || !current.hasMore) return
        moviesJob?.cancel()
        moviesJob = viewModelScope.launch {
            movies = movies.copy(loadingMore = true)
            try {
                val result = api.discoverMoviesPage(current.page + 1)
                currentCoroutineContext().ensureActive()
                movies = movies.copy(
                    loadingMore = false,
                    items = dedupeMedia(movies.items + result.items),
                    page = result.page,
                    totalPages = result.totalPages,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                movies = movies.copy(loadingMore = false)
                Log.error(TAG, "More movies failed to load: ${e.message}", e)
                AppMessages.show("Movies failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }

    fun loadSeries() {
        seriesJob?.cancel()
        seriesJob = viewModelScope.launch {
            series = series.copy(loading = true, loadingMore = false)
            try {
                val result = api.discoverTvPage(1)
                currentCoroutineContext().ensureActive()
                series = BrowseUiState(
                    hasLoaded = true,
                    items = dedupeMedia(result.items),
                    page = result.page,
                    totalPages = result.totalPages,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                series = series.copy(loading = false, hasLoaded = true)
                Log.error(TAG, "Series failed to load: ${e.message}", e)
                AppMessages.show("Series failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }

    fun loadMoreSeries() {
        val current = series
        if (current.loading || current.loadingMore || !current.hasMore) return
        seriesJob?.cancel()
        seriesJob = viewModelScope.launch {
            series = series.copy(loadingMore = true)
            try {
                val result = api.discoverTvPage(current.page + 1)
                currentCoroutineContext().ensureActive()
                series = series.copy(
                    loadingMore = false,
                    items = dedupeMedia(series.items + result.items),
                    page = result.page,
                    totalPages = result.totalPages,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                series = series.copy(loadingMore = false)
                Log.error(TAG, "More series failed to load: ${e.message}", e)
                AppMessages.show("Series failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }
}
