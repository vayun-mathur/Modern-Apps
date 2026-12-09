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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** C1: cancellation must never be reported as a failure or write stale state. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CatalogCancellationTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val scheduler = TestCoroutineScheduler()

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher(scheduler)) }
    @AfterTest fun tearDown() { Dispatchers.resetMain(); uniflixTransport = null }

    @Test fun search_cancellationException_isNotAFailure() {
        uniflixTransport = { throw CancellationException("cancelled") }
        val vm = SearchViewModel(app)
        vm.onQueryChange("dune")
        scheduler.advanceUntilIdle()
        ShadowLooper.idleMainLooper()
        // Old runCatching path set loading=false and toasted "Search failed".
        assertTrue(vm.state.loading, "cancelled search must not settle as failure: ${vm.state}")
        assertTrue(vm.state.results.isEmpty())
    }

    @Test fun search_supersededQuery_neverOverwritesNewerResults() {
        uniflixTransport = { url ->
            when {
                url.contains("hang") -> {
                    delay(5_000)
                    fakeHttpResponse(200, """{"results":[{"id":1,"title":"Stale"}]}""")
                }
                else -> fakeHttpResponse(200, """{"results":[{"id":2,"title":"Fresh"}]}""")
            }
        }
        val vm = SearchViewModel(app)
        vm.onQueryChange("hang")
        scheduler.advanceTimeBy(401)
        scheduler.runCurrent()
        vm.onQueryChange("fresh")
        scheduler.advanceTimeBy(401)
        scheduler.runCurrent()
        assertEquals(listOf("Fresh"), vm.state.results.map { it.title })
        scheduler.advanceTimeBy(10_000)
        scheduler.runCurrent()
        assertEquals(listOf("Fresh"), vm.state.results.map { it.title }, "stale query overwrote: ${vm.state}")
    }

    @Test fun browse_cancellationException_isNotAFailure() {
        uniflixTransport = { throw CancellationException("cancelled") }
        val vm = BrowseViewModel(app)
        vm.loadMovies()
        scheduler.advanceUntilIdle()
        assertTrue(vm.movies.loading, "cancelled browse must not settle as failure: ${vm.movies}")
    }
}
