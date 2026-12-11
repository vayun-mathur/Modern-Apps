package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.data.AddonPrefs
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.TmdbApi
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.WatchlistEntry
import com.vayunmathur.uniflix.domain.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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
    private val prefs = AddonPrefs(app)
    val repository = UniflixRepository.get(app)

    var state by mutableStateOf(HomeUiState(loading = true))
        private set

    private var refreshJob: Job? = null

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once initial local Room and DataStore state (continue-watching,
     * watchlist, user lists, addons, and addon preferences) have emitted at
     * least once (even when empty), without blocking startup on network calls.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _hasLoadedLocalLists = MutableStateFlow(false)

    /** Flips true once the watchlist and continue-watching DAOs emit; the TV lists start empty. */
    val hasLoadedLocalLists: StateFlow<Boolean> = _hasLoadedLocalLists.asStateFlow()

    private val _continueWatching = MutableStateFlow<List<ContinueWatchingEntry>>(emptyList())

    /** Continue-watching row source, newest first. */
    val continueWatching: StateFlow<List<ContinueWatchingEntry>> = _continueWatching.asStateFlow()

    private val _watchlist = MutableStateFlow<List<WatchlistEntry>>(emptyList())

    /** Watchlist row source, newest first. */
    val watchlist: StateFlow<List<WatchlistEntry>> = _watchlist.asStateFlow()

    init {
        loadInitialLocalState()
        refresh()
    }

    private fun loadInitialLocalState() {
        viewModelScope.launch(Dispatchers.IO) {
            val lock = Any()
            var continueLoaded = false
            var watchlistLoaded = false
            var listsLoaded = false
            var addonsLoaded = false
            var prefsLoaded = false

            fun checkReady() {
                synchronized(lock) {
                    if (continueLoaded && watchlistLoaded) {
                        _hasLoadedLocalLists.value = true
                    }
                    if (continueLoaded && watchlistLoaded && listsLoaded && addonsLoaded && prefsLoaded) {
                        _hasLoaded.value = true
                    }
                }
            }

            launch {
                try {
                    repository.continueWatching.collect { entries ->
                        _continueWatching.value = entries
                        synchronized(lock) { continueLoaded = true }
                        checkReady()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    synchronized(lock) { continueLoaded = true }
                    checkReady()
                }
            }
            launch {
                try {
                    repository.watchlist.collect { entries ->
                        _watchlist.value = entries
                        synchronized(lock) { watchlistLoaded = true }
                        checkReady()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    synchronized(lock) { watchlistLoaded = true }
                    checkReady()
                }
            }
            launch {
                try {
                    repository.userLists.first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // DB unavailable in offline/no-keystore Robolectric tests.
                } finally {
                    synchronized(lock) { listsLoaded = true }
                    checkReady()
                }
            }
            launch {
                try {
                    repository.addons.first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // DB unavailable in offline/no-keystore Robolectric tests.
                } finally {
                    synchronized(lock) { addonsLoaded = true }
                    checkReady()
                }
            }
            launch {
                try {
                    prefs.defaultAddonDbId.first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // DataStore unavailable in minimal test environments.
                } finally {
                    synchronized(lock) { prefsLoaded = true }
                    checkReady()
                }
            }
        }
    }

    /** One row's outcome: items on success, the failure on error. */
    private data class RowResult(val items: List<MediaItem>?, val error: Throwable?)

    private suspend fun fetchRow(call: suspend () -> List<MediaItem>): RowResult =
        try {
            RowResult(call(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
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

    fun watchlistSnapshot() = combine(watchlist, continueWatching) { w, _ -> w }
}
