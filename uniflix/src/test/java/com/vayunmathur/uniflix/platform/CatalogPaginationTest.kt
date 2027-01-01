package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** C2: browse/search load subsequent pages, deduped, until the last page. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CatalogPaginationTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val scheduler = TestCoroutineScheduler()
    private var requests = 0

    @BeforeTest fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
        requests = 0
        uniflixTransport = { url ->
            requests++
            when {
                url.contains("page=2") || url.contains("/page/2.json") -> fakeHttpResponse(
                    200,
                    "{\"page\":2,\"total_pages\":2,\"results\":[{\"id\":2,\"title\":\"Dup\"},{\"id\":3,\"title\":\"Third\"}]}",
                )
                else -> fakeHttpResponse(
                    200,
                    "{\"page\":1,\"total_pages\":2,\"results\":[{\"id\":1,\"title\":\"First\"},{\"id\":2,\"title\":\"Second\"}]}",
                )
            }
        }
    }

    @AfterTest fun tearDown() { Dispatchers.resetMain(); uniflixTransport = null }

    private fun await(cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            scheduler.advanceUntilIdle()
            ShadowLooper.idleMainLooper()
            if (cond()) return true
            Thread.sleep(20)
        }
        return cond()
    }

    @Test fun browse_loadMoreAppendsDedupedAndStopsAtEnd() {
        val vm = BrowseViewModel(app)
        vm.loadMovies()
        assertTrue(await { vm.movies.items.size == 2 }, "movies=${vm.movies}")
        assertTrue(vm.movies.hasMore)
        vm.loadMoreMovies()
        assertTrue(await { vm.movies.items.size == 3 }, "movies=${vm.movies}")
        assertEquals(listOf(1, 2, 3), vm.movies.items.map { it.tmdbId })
        assertTrue(!vm.movies.hasMore)
        val before = requests
        vm.loadMoreMovies()
        scheduler.advanceUntilIdle()
        assertEquals(before, requests, "load-more past the end must not fetch")
    }

    @Test fun search_loadMoreAppendsDeduped() {
        val vm = SearchViewModel(app)
        vm.onQueryChange("x")
        assertTrue(await { vm.state.results.size == 2 }, "state=${vm.state}")
        vm.loadMore()
        assertTrue(await { vm.state.results.size == 3 }, "state=${vm.state}")
        assertEquals(listOf(1, 2, 3), vm.state.results.map { it.tmdbId })
        assertTrue(!vm.state.hasMore)
    }
}
