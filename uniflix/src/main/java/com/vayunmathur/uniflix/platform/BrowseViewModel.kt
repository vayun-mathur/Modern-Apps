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
import com.vayunmathur.uniflix.data.CachedBrowsePage
import com.vayunmathur.uniflix.data.CatalogDiskCache
import com.vayunmathur.uniflix.data.TmdbApi
import com.vayunmathur.uniflix.data.TmdbPage
import com.vayunmathur.uniflix.domain.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
internal fun dedupeMedia(items: List<MediaItem>): List<MediaItem> = items.distinctBy { it.mediaType to it.tmdbId }

/** Browse View Model: a application implementation for browse view model. */
class BrowseViewModel internal constructor(
    app: Application,
    private val catalogCache: CatalogDiskCache,
    private val ioDispatcher: CoroutineDispatcher,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(
        app = app,
        catalogCache = CatalogDiskCache(app),
        ioDispatcher = Dispatchers.IO,
    )

    private val api = TmdbApi()

    var movies by mutableStateOf(BrowseUiState())
        private set
    var series by mutableStateOf(BrowseUiState())
        private set

    private var moviesJob: Job? = null
    private var seriesJob: Job? = null

    fun loadMovies() {
        moviesJob?.cancel()
        moviesJob =
            loadFirstPage(
                label = "Movies",
                currentState = { movies },
                updateState = { movies = it },
                readCache = { catalogCache.readBrowseMovies() },
                writeCache = { catalogCache.writeBrowseMovies(it) },
                fetchPage = { api.discoverMoviesPage(1) },
            )
    }

    fun loadMoreMovies() {
        val current = movies
        if (current.loading || current.loadingMore || !current.hasMore) return
        moviesJob?.cancel()
        moviesJob =
            viewModelScope.launch {
                movies = movies.copy(loadingMore = true)
                try {
                    val result = api.discoverMoviesPage(current.page + 1)
                    currentCoroutineContext().ensureActive()
                    movies =
                        movies.copy(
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
        seriesJob =
            loadFirstPage(
                label = "Series",
                currentState = { series },
                updateState = { series = it },
                readCache = { catalogCache.readBrowseTv() },
                writeCache = { catalogCache.writeBrowseTv(it) },
                fetchPage = { api.discoverTvPage(1) },
            )
    }

    private fun loadFirstPage(
        label: String,
        currentState: () -> BrowseUiState,
        updateState: (BrowseUiState) -> Unit,
        readCache: () -> CachedBrowsePage?,
        writeCache: (CachedBrowsePage) -> Unit,
        fetchPage: suspend () -> TmdbPage,
    ): Job =
        viewModelScope.launch {
            updateState(currentState().copy(loading = true, loadingMore = false))
            var freshReceived = false
            val cacheJob =
                if (currentState().items.isEmpty()) {
                    launch {
                        val cached = withContext(ioDispatcher) { readCache() } ?: return@launch
                        if (!freshReceived && cached.items.isNotEmpty() && currentState().items.isEmpty()) {
                            updateState(
                                currentState().copy(
                                    hasLoaded = true,
                                    items = dedupeMedia(cached.items),
                                    page = 1,
                                    totalPages = cached.totalPages.coerceAtLeast(1),
                                ),
                            )
                        }
                    }
                } else {
                    null
                }
            try {
                val result = fetchPage()
                currentCoroutineContext().ensureActive()
                freshReceived = true
                cacheJob?.cancel()
                val deduped = dedupeMedia(result.items)
                updateState(
                    BrowseUiState(
                        hasLoaded = true,
                        items = deduped,
                        page = result.page,
                        totalPages = result.totalPages,
                    ),
                )
                viewModelScope.launch(ioDispatcher) {
                    writeCache(CachedBrowsePage(items = deduped, totalPages = result.totalPages))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                cacheJob?.join()
                updateState(currentState().copy(loading = false, hasLoaded = true))
                Log.error(TAG, "$label failed to load: ${e.message}", e)
                AppMessages.show("$label failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }

    fun loadMoreSeries() {
        val current = series
        if (current.loading || current.loadingMore || !current.hasMore) return
        seriesJob?.cancel()
        seriesJob =
            viewModelScope.launch {
                series = series.copy(loadingMore = true)
                try {
                    val result = api.discoverTvPage(current.page + 1)
                    currentCoroutineContext().ensureActive()
                    series =
                        series.copy(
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
