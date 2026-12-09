package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.uniflix.data.uniflixTransport
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.StreamProvider
import com.vayunmathur.uniflix.domain.VideoSource
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Provider fallback after a playback failure: Retry re-resolves fresh, and
 * the automatic fallback resolves once from the next provider, never twice.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderFallbackTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @BeforeTest fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        uniflixTransport = { throw java.io.IOException("offline test double") }
    }

    @AfterTest fun tearDown() {
        Dispatchers.resetMain()
        uniflixTransport = null
    }

    private fun await(cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 15_000 // FIXTURE RELATIVE-TIME EXCEPTION: deadline poll, not a fixture
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(20)
        }
        return cond()
    }

    private class CountingProvider(
        override val name: String,
        private val url: String,
        private val failuresBeforeSuccess: Int = 0,
    ) : StreamProvider() {
        override val supports4k: Boolean = false
        var resolveCount: Int = 0
            private set

        override suspend fun resolve(
            tmdbId: Int,
            mediaType: MediaType,
            season: Int,
            episode: Int,
            server: String?,
        ): VideoSource {
            resolveCount++
            if (resolveCount <= failuresBeforeSuccess) error("$name session expired")
            return VideoSource(url, name)
        }
    }

    @Test fun fallbackResolvesNextProviderOnceAndTracksSource() {
        val vm = DetailViewModel(app)
        val first = CountingProvider("First", "https://a.example/1.m3u8")
        val second = CountingProvider("Second", "https://b.example/2.m3u8")
        vm.streamProviders = listOf(first, second)
        vm.resolve(MediaType.MOVIE, 42)
        assertTrue(await { vm.state.source != null }, "state=${vm.state}")
        assertEquals("test-0", vm.state.sourceAddonId)

        vm.tryProviderFallback(MediaType.MOVIE, 42)
        assertTrue(await { vm.state.source?.streamUrl == "https://b.example/2.m3u8" }, "state=${vm.state}")
        assertEquals("test-1", vm.state.sourceAddonId)
        assertTrue(vm.state.providerFallbackAttempted)
        assertEquals(1, first.resolveCount, "failing provider must not be re-resolved")
        assertEquals(1, second.resolveCount)

        // A second failure must not loop: no further resolves.
        vm.tryProviderFallback(MediaType.MOVIE, 42)
        Thread.sleep(50)
        assertEquals(1, second.resolveCount)
    }

    @Test fun allFailedMessageIncludesEveryProviderReason() {
        val errors = linkedMapOf("addon-a" to "a broke", "addon-b" to "b broke")
        val failures = mapOf<String, Throwable>(
            "addon-a" to IllegalStateException("a authored reason"),
            "addon-b" to IllegalStateException("b authored reason"),
        )
        val message = allFailedMessage(errors, failures) { it.message ?: "?" }
        assertTrue("addon-a: a authored reason" in message, message)
        assertTrue("addon-b: b authored reason" in message, message)
        // A single failure keeps its bare reason, as before.
        assertEquals(
            "a authored reason",
            allFailedMessage(mapOf("addon-a" to "a broke"), failures) { it.message ?: "?" },
        )
        assertEquals("Unknown error", allFailedMessage(emptyMap(), emptyMap()) { "?" })
    }

    @Test fun retryResolveMintsFreshSourceInsteadOfReplaying() {
        val vm = DetailViewModel(app)
        val flaky = CountingProvider("Flaky", "https://a.example/fresh.m3u8", failuresBeforeSuccess = 1)
        vm.streamProviders = listOf(flaky)
        vm.resolve(MediaType.MOVIE, 42)
        assertTrue(await { vm.state.resolveError != null }, "state=${vm.state}")

        vm.retryResolve(MediaType.MOVIE, 42)
        assertTrue(await { vm.state.source != null }, "state=${vm.state}")
        assertEquals(2, flaky.resolveCount)
        assertEquals("test-0", vm.state.sourceAddonId)
    }
}
