package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.CachedBrowsePage
import com.vayunmathur.uniflix.data.CachedHomeCatalog
import com.vayunmathur.uniflix.data.CatalogDiskCache
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.WatchlistEntry
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Startup readiness and stale-while-revalidate disk cache tests for
 * [HomeViewModel] and [BrowseViewModel].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CatalogStartupAndCacheTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher get() = UnconfinedTestDispatcher(scheduler)
    private lateinit var cache: CatalogDiskCache

    @BeforeTest
    fun setUp() {
        FakeAndroidKeyStore.install()
        Dispatchers.setMain(dispatcher)
        val db =
            Room
                .inMemoryDatabaseBuilder(app, UniflixDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        com.vayunmathur.library.util.databases[UniflixDatabase::class] = db
        UniflixRepository.resetInstanceForTest()
        cache = CatalogDiskCache(app)
        cache.clear()
    }

    @AfterTest
    fun tearDown() {
        cache.clear()
        uniflixTransport = null
        Dispatchers.resetMain()
    }

    private fun movie(
        id: Int,
        title: String,
    ) = MediaItem(
        tmdbId = id,
        mediaType = MediaType.MOVIE,
        title = title,
        posterPath = "/m-$id.jpg",
    )

    private fun show(
        id: Int,
        title: String,
    ) = MediaItem(
        tmdbId = id,
        mediaType = MediaType.TV,
        title = title,
        posterPath = "/s-$id.jpg",
    )

    @Test
    fun home_hasLoadedGatesOnContinueWatchingAndWatchlistWithoutNonHomeTablesOrNetwork() {
        val continueFlow = MutableSharedFlow<List<ContinueWatchingEntry>>(replay = 0, extraBufferCapacity = 1)
        val watchlistFlow = MutableSharedFlow<List<WatchlistEntry>>(replay = 0, extraBufferCapacity = 1)
        uniflixTransport = {
            delay(10_000)
            fakeHttpResponse(200, """{"results":[]}""")
        }

        val vm =
            HomeViewModel(
                app = app,
                catalogCache = cache,
                ioDispatcher = dispatcher,
                continueWatchingSource = { continueFlow },
                watchlistSource = { watchlistFlow },
            )
        scheduler.runCurrent()
        assertFalse(vm.hasLoadedLocalLists.value)
        assertFalse(vm.hasLoaded.value)

        assertTrue(continueFlow.tryEmit(emptyList()))
        scheduler.runCurrent()
        assertFalse(vm.hasLoadedLocalLists.value)
        assertFalse(vm.hasLoaded.value)

        // Flipping watchlist completes Home's local readiness without waiting on
        // userLists, addons, AddonPrefs DataStore, or live TMDB network calls.
        assertTrue(watchlistFlow.tryEmit(emptyList()))
        scheduler.runCurrent()
        assertTrue(vm.hasLoadedLocalLists.value)
        assertTrue(vm.hasLoaded.value)
        assertTrue(vm.state.loading)
    }

    @Test
    fun home_hydratesCachedRowsImmediatelyBeforeNetworkAndWritesFreshSnapshot() {
        cache.writeHome(
            CachedHomeCatalog(
                trendingMovies = listOf(movie(1, "Cached Trending Film")),
                trendingTv = listOf(show(2, "Cached Trending Show")),
                topMovies = listOf(movie(3, "Cached Top Film")),
                topTv = listOf(show(4, "Cached Top Show")),
            ),
        )
        uniflixTransport = { url ->
            delay(5_000)
            when {
                url.contains("/trending/movie") ->
                    fakeHttpResponse(200, """{"results":[{"id":101,"title":"Fresh Trending Film"}]}""")
                url.contains("/trending/tv") ->
                    fakeHttpResponse(200, """{"results":[{"id":102,"name":"Fresh Trending Show","media_type":"tv"}]}""")
                url.contains("/top/movie") ->
                    fakeHttpResponse(200, """{"results":[{"id":103,"title":"Fresh Top Film"}]}""")
                url.contains("/top/tv") ->
                    fakeHttpResponse(200, """{"results":[{"id":104,"name":"Fresh Top Show","media_type":"tv"}]}""")
                else -> fakeHttpResponse(404, "{}")
            }
        }

        val continueFlow = MutableSharedFlow<List<ContinueWatchingEntry>>(replay = 1).apply { tryEmit(emptyList()) }
        val watchlistFlow = MutableSharedFlow<List<WatchlistEntry>>(replay = 1).apply { tryEmit(emptyList()) }
        val vm =
            HomeViewModel(
                app = app,
                catalogCache = cache,
                ioDispatcher = dispatcher,
                continueWatchingSource = { continueFlow },
                watchlistSource = { watchlistFlow },
            )
        scheduler.runCurrent()

        // Cached posters are already visible while remote refresh is still in flight.
        assertTrue(vm.hasLoaded.value)
        assertTrue(vm.state.loading)
        assertEquals(listOf("Cached Trending Film"), vm.state.trendingMovies.map { it.title })
        assertEquals(listOf("Cached Trending Show"), vm.state.trendingTv.map { it.title })
        assertEquals(listOf("Cached Top Film"), vm.state.topMovies.map { it.title })
        assertEquals(listOf("Cached Top Show"), vm.state.topTv.map { it.title })

        // Remote refresh settles and updates both UI state and disk cache.
        scheduler.advanceUntilIdle()
        ShadowLooper.idleMainLooper()
        assertFalse(vm.state.loading)
        assertEquals(listOf("Fresh Trending Film"), vm.state.trendingMovies.map { it.title })
        assertEquals(listOf("Fresh Trending Show"), vm.state.trendingTv.map { it.title })
        assertEquals(listOf("Fresh Top Film"), vm.state.topMovies.map { it.title })
        assertEquals(listOf("Fresh Top Show"), vm.state.topTv.map { it.title })

        val persisted = cache.readHome()
        assertNotNull(persisted)
        assertEquals(listOf("Fresh Trending Film"), persisted.trendingMovies.map { it.title })
        assertEquals(listOf("Fresh Top Show"), persisted.topTv.map { it.title })
    }

    @Test
    fun home_preservesCachedRowsWhenRemoteRowsFail() {
        cache.writeHome(
            CachedHomeCatalog(
                trendingMovies = listOf(movie(1, "Cached Trending Film")),
                trendingTv = listOf(show(2, "Cached Trending Show")),
                topMovies = listOf(movie(3, "Cached Top Film")),
                topTv = listOf(show(4, "Cached Top Show")),
            ),
        )
        uniflixTransport = { url ->
            when {
                url.contains("/trending/movie") ->
                    fakeHttpResponse(200, """{"results":[{"id":101,"title":"Fresh Trending Film"}]}""")
                else -> throw IOException("offline test failure")
            }
        }

        val continueFlow = MutableSharedFlow<List<ContinueWatchingEntry>>(replay = 1).apply { tryEmit(emptyList()) }
        val watchlistFlow = MutableSharedFlow<List<WatchlistEntry>>(replay = 1).apply { tryEmit(emptyList()) }
        val vm =
            HomeViewModel(
                app = app,
                catalogCache = cache,
                ioDispatcher = dispatcher,
                continueWatchingSource = { continueFlow },
                watchlistSource = { watchlistFlow },
            )
        scheduler.advanceUntilIdle()
        ShadowLooper.idleMainLooper()

        assertFalse(vm.state.loading)
        assertEquals(listOf("Fresh Trending Film"), vm.state.trendingMovies.map { it.title })
        assertNull(vm.state.trendingMoviesError)
        // Failed rows keep cached items on screen instead of wiping to emptyList().
        assertEquals(listOf("Cached Trending Show"), vm.state.trendingTv.map { it.title })
        assertEquals(listOf("Cached Top Film"), vm.state.topMovies.map { it.title })
        assertEquals(listOf("Cached Top Show"), vm.state.topTv.map { it.title })
        assertNotNull(vm.state.trendingTvError)

        // Disk cache keeps the refreshed row and the previously cached rows intact.
        val persisted = cache.readHome()
        assertNotNull(persisted)
        assertEquals(listOf("Fresh Trending Film"), persisted.trendingMovies.map { it.title })
        assertEquals(listOf("Cached Trending Show"), persisted.trendingTv.map { it.title })
        assertEquals(listOf("Cached Top Film"), persisted.topMovies.map { it.title })
        assertEquals(listOf("Cached Top Show"), persisted.topTv.map { it.title })
    }

    @Test
    fun home_preservesCachedRowsWhenAllRemoteRowsFailImmediately() {
        cache.writeHome(
            CachedHomeCatalog(
                trendingMovies = listOf(movie(1, "Cached Only Film")),
                trendingTv = listOf(show(2, "Cached Only Show")),
                topMovies = listOf(movie(3, "Cached Top Film")),
                topTv = listOf(show(4, "Cached Top Show")),
            ),
        )
        uniflixTransport = { throw IOException("offline") }

        val continueFlow = MutableSharedFlow<List<ContinueWatchingEntry>>(replay = 1).apply { tryEmit(emptyList()) }
        val watchlistFlow = MutableSharedFlow<List<WatchlistEntry>>(replay = 1).apply { tryEmit(emptyList()) }
        val vm =
            HomeViewModel(
                app = app,
                catalogCache = cache,
                ioDispatcher = dispatcher,
                continueWatchingSource = { continueFlow },
                watchlistSource = { watchlistFlow },
            )
        scheduler.advanceUntilIdle()
        ShadowLooper.idleMainLooper()

        assertFalse(vm.state.loading)
        assertEquals(listOf("Cached Only Film"), vm.state.trendingMovies.map { it.title })
        assertEquals(listOf("Cached Only Show"), vm.state.trendingTv.map { it.title })
        assertEquals(listOf("Cached Top Film"), vm.state.topMovies.map { it.title })
        assertEquals(listOf("Cached Top Show"), vm.state.topTv.map { it.title })
    }

    @Test
    fun browse_hydratesCachedPage1ImmediatelyAndUpdatesOnRefresh() {
        cache.writeBrowseMovies(
            CachedBrowsePage(items = listOf(movie(10, "Cached Browse Movie")), totalPages = 4),
        )
        cache.writeBrowseTv(
            CachedBrowsePage(items = listOf(show(20, "Cached Browse Series")), totalPages = 3),
        )
        uniflixTransport = { url ->
            delay(5_000)
            when {
                url.contains("/discover/movie") ->
                    fakeHttpResponse(
                        200,
                        """{"page":1,"total_pages":6,"results":[{"id":110,"title":"Fresh Browse Movie"}]}""",
                    )
                url.contains("/discover/tv") ->
                    fakeHttpResponse(
                        200,
                        """{"page":1,"total_pages":5,"results":[{"id":120,"name":"Fresh Browse Series","media_type":"tv"}]}""",
                    )
                else -> fakeHttpResponse(404, "{}")
            }
        }

        val vm = BrowseViewModel(app, cache, dispatcher)
        vm.loadMovies()
        vm.loadSeries()
        scheduler.runCurrent()

        // Cached page 1 hydrates immediately while background refresh runs.
        assertTrue(vm.movies.loading)
        assertTrue(vm.movies.hasLoaded)
        assertEquals(listOf("Cached Browse Movie"), vm.movies.items.map { it.title })
        assertEquals(4, vm.movies.totalPages)

        assertTrue(vm.series.loading)
        assertTrue(vm.series.hasLoaded)
        assertEquals(listOf("Cached Browse Series"), vm.series.items.map { it.title })
        assertEquals(3, vm.series.totalPages)

        // Fresh page 1 replaces cached items and persists to disk.
        scheduler.advanceUntilIdle()
        ShadowLooper.idleMainLooper()
        assertFalse(vm.movies.loading)
        assertEquals(listOf("Fresh Browse Movie"), vm.movies.items.map { it.title })
        assertEquals(6, vm.movies.totalPages)
        assertFalse(vm.series.loading)
        assertEquals(listOf("Fresh Browse Series"), vm.series.items.map { it.title })
        assertEquals(5, vm.series.totalPages)

        assertEquals(listOf("Fresh Browse Movie"), cache.readBrowseMovies()?.items?.map { it.title })
        assertEquals(6, cache.readBrowseMovies()?.totalPages)
        assertEquals(listOf("Fresh Browse Series"), cache.readBrowseTv()?.items?.map { it.title })
        assertEquals(5, cache.readBrowseTv()?.totalPages)
    }

    @Test
    fun browse_keepsCachedPage1WhenRemoteRefreshFailsOffline() {
        cache.writeBrowseMovies(
            CachedBrowsePage(items = listOf(movie(10, "Offline Cached Movie")), totalPages = 2),
        )
        cache.writeBrowseTv(
            CachedBrowsePage(items = listOf(show(20, "Offline Cached Series")), totalPages = 2),
        )
        uniflixTransport = { throw IOException("offline") }

        val vm = BrowseViewModel(app, cache, dispatcher)
        vm.loadMovies()
        vm.loadSeries()
        scheduler.advanceUntilIdle()
        ShadowLooper.idleMainLooper()

        assertFalse(vm.movies.loading)
        assertTrue(vm.movies.hasLoaded)
        assertEquals(listOf("Offline Cached Movie"), vm.movies.items.map { it.title })
        assertFalse(vm.series.loading)
        assertTrue(vm.series.hasLoaded)
        assertEquals(listOf("Offline Cached Series"), vm.series.items.map { it.title })
    }
}
