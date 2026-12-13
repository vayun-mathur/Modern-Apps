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
import com.vayunmathur.uniflix.data.CachedHomeCatalog
import com.vayunmathur.uniflix.data.CatalogDiskCache
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.TmdbApi
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.WatchlistEntry
import com.vayunmathur.uniflix.domain.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "HomeViewModel"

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
class HomeViewModel internal constructor(
    app: Application,
    private val catalogCache: CatalogDiskCache,
    private val ioDispatcher: CoroutineDispatcher,
    private val continueWatchingSource: (UniflixRepository) -> Flow<List<ContinueWatchingEntry>>,
    private val watchlistSource: (UniflixRepository) -> Flow<List<WatchlistEntry>>,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(
        app = app,
        catalogCache = CatalogDiskCache(app),
        ioDispatcher = Dispatchers.IO,
        continueWatchingSource = { it.continueWatching },
        watchlistSource = { it.watchlist },
    )

    private val api = TmdbApi()
    val repository = UniflixRepository.get(app)

    var state by mutableStateOf(HomeUiState(loading = true))
        private set

    private var refreshJob: Job? = null
    private var hasFreshTrendingMovies = false
    private var hasFreshTrendingTv = false
    private var hasFreshTopMovies = false
    private var hasFreshTopTv = false

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once Home's local sources (continue-watching, watchlist, and
     * the disk-cached TMDB Home rows) have settled (even when empty), without
     * blocking startup on non-Home tables (`userLists`, `addons`, `AddonPrefs`)
     * or live network calls.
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
        val readiness =
            StartupReadiness(
                onLocalListsReady = { _hasLoadedLocalLists.value = true },
                onAllReady = { _hasLoaded.value = true },
            )
        hydrateCachedHomeRows(readiness)
        viewModelScope.launch(ioDispatcher) {
            collectStartupFlow(
                "continueWatching",
                { continueWatchingSource(repository) },
                _continueWatching,
            ) {
                readiness.markContinueLoaded()
            }
            collectStartupFlow(
                "watchlist",
                { watchlistSource(repository) },
                _watchlist,
            ) {
                readiness.markWatchlistLoaded()
            }
        }
    }

    private fun hydrateCachedHomeRows(readiness: StartupReadiness) {
        viewModelScope.launch {
            try {
                val cached = withContext(ioDispatcher) { catalogCache.readHome() }
                if (cached != null) applyCachedHome(cached)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                Log.status(TAG, "Cached home catalog unavailable at startup: ${e.message}")
            } finally {
                readiness.markCacheLoaded()
            }
        }
    }

    private fun applyCachedHome(cached: CachedHomeCatalog) {
        state =
            state.copy(
                trendingMovies = mergeCachedRow(hasFreshTrendingMovies, state.trendingMovies, cached.trendingMovies),
                trendingTv = mergeCachedRow(hasFreshTrendingTv, state.trendingTv, cached.trendingTv),
                topMovies = mergeCachedRow(hasFreshTopMovies, state.topMovies, cached.topMovies),
                topTv = mergeCachedRow(hasFreshTopTv, state.topTv, cached.topTv),
            )
    }

    private fun mergeCachedRow(
        hasFresh: Boolean,
        current: List<MediaItem>,
        cached: List<MediaItem>,
    ): List<MediaItem> = if (hasFresh) current else current.ifEmpty { cached }

    private fun <T> CoroutineScope.collectStartupFlow(
        label: String,
        source: () -> Flow<T>,
        target: MutableStateFlow<T>,
        onFirstOrError: () -> Unit,
    ) {
        launch {
            try {
                source().collect { value ->
                    target.value = value
                    onFirstOrError()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                Log.status(TAG, "Local $label stream unavailable at startup: ${e.message}")
                onFirstOrError()
            }
        }
    }

    private class StartupReadiness(
        private val onLocalListsReady: () -> Unit,
        private val onAllReady: () -> Unit,
    ) {
        private val lock = Any()
        private var continueLoaded = false
        private var watchlistLoaded = false
        private var cacheLoaded = false

        fun markContinueLoaded() =
            synchronized(lock) {
                continueLoaded = true
                checkReady()
            }

        fun markWatchlistLoaded() =
            synchronized(lock) {
                watchlistLoaded = true
                checkReady()
            }

        fun markCacheLoaded() =
            synchronized(lock) {
                cacheLoaded = true
                checkReady()
            }

        private fun checkReady() {
            val localListsReady = continueLoaded && watchlistLoaded
            if (localListsReady) onLocalListsReady()
            if (localListsReady && cacheLoaded) onAllReady()
        }
    }

    /** One row's outcome: items on success, the failure on error. */
    private data class RowResult(
        val items: List<MediaItem>?,
        val error: Throwable?,
    )

    private suspend fun fetchRow(call: suspend () -> List<MediaItem>): RowResult =
        try {
            RowResult(call(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught")
            e: Throwable,
        ) {
            RowResult(null, e)
        }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                state =
                    state.copy(
                        loading = true,
                        trendingMoviesError = null,
                        trendingTvError = null,
                        topMoviesError = null,
                        topTvError = null,
                    )
                // All four rows concurrently: one slow or failing row must
                // not delay or discard the others.
                val (movies, tv, topM, topT) =
                    coroutineScope {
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
                applyRefreshResults(movies, tv, topM, topT)
            }
    }

    private fun applyRefreshResults(
        movies: RowResult,
        tv: RowResult,
        topM: RowResult,
        topT: RowResult,
    ) {
        val app = getApplication<Application>()
        reportRowError(app, "Trending movies", movies)
        reportRowError(app, "Trending series", tv)
        reportRowError(app, "Top-rated movies", topM)
        reportRowError(app, "Top-rated series", topT)
        if (movies.items != null) hasFreshTrendingMovies = true
        if (tv.items != null) hasFreshTrendingTv = true
        if (topM.items != null) hasFreshTopMovies = true
        if (topT.items != null) hasFreshTopTv = true
        // Preserve previously displayed / cached items when a remote row fails.
        val merged =
            CachedHomeCatalog(
                trendingMovies = movies.items ?: state.trendingMovies,
                trendingTv = tv.items ?: state.trendingTv,
                topMovies = topM.items ?: state.topMovies,
                topTv = topT.items ?: state.topTv,
            )
        state =
            state.copy(
                loading = false,
                trendingMovies = merged.trendingMovies,
                trendingTv = merged.trendingTv,
                topMovies = merged.topMovies,
                topTv = merged.topTv,
                trendingMoviesError = movies.error?.let { app.friendlyError(it) },
                trendingTvError = tv.error?.let { app.friendlyError(it) },
                topMoviesError = topM.error?.let { app.friendlyError(it) },
                topTvError = topT.error?.let { app.friendlyError(it) },
            )
        persistHomeCache(movies, tv, topM, topT, merged)
    }

    private fun reportRowError(
        app: Application,
        label: String,
        result: RowResult,
    ) {
        result.error?.let {
            Log.error(TAG, "$label failed to load: ${it.message}", it)
            AppMessages.show("$label failed to load: ${app.friendlyError(it)}")
        }
    }

    private fun persistHomeCache(
        movies: RowResult,
        tv: RowResult,
        topM: RowResult,
        topT: RowResult,
        merged: CachedHomeCatalog,
    ) {
        val results = listOf(movies, tv, topM, topT)
        if (results.none { it.items != null }) return
        val anyFailed = results.any { it.items == null }
        viewModelScope.launch(ioDispatcher) {
            val previous = if (anyFailed) catalogCache.readHome() else null
            catalogCache.writeHome(
                CachedHomeCatalog(
                    trendingMovies = resolveRowForCache(movies, merged.trendingMovies, previous?.trendingMovies),
                    trendingTv = resolveRowForCache(tv, merged.trendingTv, previous?.trendingTv),
                    topMovies = resolveRowForCache(topM, merged.topMovies, previous?.topMovies),
                    topTv = resolveRowForCache(topT, merged.topTv, previous?.topTv),
                ),
            )
        }
    }

    private fun resolveRowForCache(
        result: RowResult,
        merged: List<MediaItem>,
        previous: List<MediaItem>?,
    ): List<MediaItem> = result.items ?: merged.ifEmpty { previous.orEmpty() }

    fun watchlistSnapshot() = combine(watchlist, continueWatching) { w, _ -> w }
}
