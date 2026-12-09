package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

/** C5: home rows load concurrently and fail in isolation. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeRowIsolationTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val scheduler = TestCoroutineScheduler()
    private val started = mutableListOf<String>()

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        com.vayunmathur.library.util.databases[UniflixDatabase::class] = db
        UniflixRepository.resetInstanceForTest()
        started.clear()
        uniflixTransport = { url ->
            started += url
            when {
                url.contains("/trending/movie") -> {
                    delay(5_000)
                    fakeHttpResponse(200, "{\"results\":[{\"id\":1,\"title\":\"Trending Film\"}]}")
                }
                url.contains("/trending/tv") -> fakeHttpResponse(500, "{}")
                url.contains("/top/movie") -> fakeHttpResponse(200, "{\"results\":[{\"id\":3,\"title\":\"Top Film\"}]}")
                url.contains("/top/tv") -> fakeHttpResponse(500, "{}")
                else -> fakeHttpResponse(404, "{}")
            }
        }
    }

    @AfterTest fun tearDown() { Dispatchers.resetMain(); uniflixTransport = null }

    @Test fun home_rowsStartConcurrentlyAndFailInIsolation() {
        val vm = HomeViewModel(app)
        scheduler.runCurrent()
        // The slow trending-movies row has not finished, yet every other
        // row has already started: loading is concurrent, not sequential.
        assertTrue(started.any { it.contains("/trending/tv") }, "started=$started")
        assertTrue(started.any { it.contains("/top/movie") }, "started=$started")
        assertTrue(started.any { it.contains("/top/tv") }, "started=$started")
        scheduler.advanceUntilIdle()
        ShadowLooper.idleMainLooper()
        assertEquals(listOf("Trending Film"), vm.state.trendingMovies.map { it.title })
        assertEquals(listOf("Top Film"), vm.state.topMovies.map { it.title })
        assertTrue(vm.state.trendingTv.isEmpty())
        assertTrue(vm.state.topTv.isEmpty())
        assertNotNull(vm.state.trendingTvError)
        assertNotNull(vm.state.topTvError)
        assertNull(vm.state.trendingMoviesError)
        assertNull(vm.state.topMoviesError)
        assertTrue(!vm.state.loading)
    }
}
