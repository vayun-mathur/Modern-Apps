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
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.domain.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** Home rows: trending + top-rated, served by the self-hosted TMDB proxy. */
data class HomeUiState(
    val loading: Boolean = false,
    val trendingMovies: List<MediaItem> = emptyList(),
    val trendingTv: List<MediaItem> = emptyList(),
    val topMovies: List<MediaItem> = emptyList(),
    val topTv: List<MediaItem> = emptyList(),
    val trendingMoviesError: String? = null,
    val trendingTvError: String? = null,
    val topMoviesError: String? = null,
    val topTvError: String? = null,
)

/** Home View Model: a application implementation for home view model. */
class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val api = TmdbApi()
    val repository = UniflixRepository.get(app)

    var state by mutableStateOf(HomeUiState())
        private set

    private var refreshJob: Job? = null

    init {
        refresh()
    }

    /** One row's outcome: items on success, the failure on error. */
    private data class RowResult(val items: List<MediaItem>?, val error: Exception?)

    private suspend fun fetchRow(call: suspend () -> List<MediaItem>): RowResult =
        try {
            RowResult(call(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RowResult(null, e)
        }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            state = state.copy(
                loading = true,
                trendingMoviesError = null,
                trendingTvError = null,
                topMoviesError = null,
                topTvError = null,
            )
            try {
                // All four rows concurrently: one slow or failing row must
                // not delay or discard the others.
                val (movies, tv, topM, topT) = coroutineScope {
                    val moviesDeferred = async { fetchRow { api.trendingMovies() } }
                    val tvDeferred = async { fetchRow { api.trendingTv() } }
                    val topMoviesDeferred = async { fetchRow { api.topRatedMovies() } }
                    val topTvDeferred = async { fetchRow { api.topRatedTv() } }
                    listOf(
                        moviesDeferred.await(),
                        tvDeferred.await(),
                        topMoviesDeferred.await(),
                        topTvDeferred.await(),
                    )
                }
                currentCoroutineContext().ensureActive()
                val app = getApplication<Application>()
                fun report(label: String, result: RowResult) {
                    result.error?.let {
                        AppMessages.show("$label failed to load: ${app.friendlyError(it)}")
                    }
                }
                report("Trending movies", movies)
                report("Trending series", tv)
                report("Top-rated movies", topM)
                report("Top-rated series", topT)
                state = state.copy(
                    loading = false,
                    trendingMovies = movies.items ?: emptyList(),
                    trendingTv = tv.items ?: emptyList(),
                    topMovies = topM.items ?: emptyList(),
                    topTv = topT.items ?: emptyList(),
                    trendingMoviesError = movies.error?.let { app.friendlyError(it) },
                    trendingTvError = tv.error?.let { app.friendlyError(it) },
                    topMoviesError = topM.error?.let { app.friendlyError(it) },
                    topTvError = topT.error?.let { app.friendlyError(it) },
                )
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    private val _hasLoadedLocalLists = MutableStateFlow(false)

    /** Flips true once the watchlist/continue-watching DAOs emit; the TV lists start empty. */
    val hasLoadedLocalLists: StateFlow<Boolean> = _hasLoadedLocalLists.asStateFlow()

    /** Continue-watching row source, newest first. */
    val continueWatching get() = repository.continueWatching.onEach { _hasLoadedLocalLists.value = true }

    /** Watchlist row source, newest first. */
    val watchlist get() = repository.watchlist.onEach { _hasLoadedLocalLists.value = true }

    fun watchlistSnapshot() = combine(repository.watchlist, repository.continueWatching) { w, _ -> w }
}
