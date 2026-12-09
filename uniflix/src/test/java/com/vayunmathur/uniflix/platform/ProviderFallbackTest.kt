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
import kotlinx.coroutines.CompletableDeferred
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

    /** First resolve blocks on [gate]; later resolves return immediately. */
    private class GatedProvider : StreamProvider() {
        override val name: String = "Gated"
        override val supports4k: Boolean = false
        val gate = CompletableDeferred<Unit>()
        var calls: Int = 0
            private set

        override suspend fun resolve(
            tmdbId: Int,
            mediaType: MediaType,
            season: Int,
            episode: Int,
            server: String?,
        ): VideoSource {
            calls++
            if (calls == 1) {
                gate.await()
                return VideoSource("https://a.example/stale.m3u8", name)
            }
            return VideoSource("https://a.example/fresh.m3u8", name)
        }
    }

    @Test fun supersededResolveMayNotWriteStateAndRetryIsGuardedWhileResolving() {
        val vm = DetailViewModel(app)
        val gated = GatedProvider()
        vm.streamProviders = listOf(gated)
        vm.resolve(MediaType.MOVIE, 42)
        assertTrue(vm.state.resolving, "state=${vm.state}")

        // Retry during an in-flight resolve is ignored, not interleaved.
        vm.retryResolve(MediaType.MOVIE, 42)
        assertEquals(1, gated.calls)

        // A newer resolve supersedes the gated one.
        vm.resolve(MediaType.MOVIE, 42)
        assertTrue(await { vm.state.source?.streamUrl == "https://a.example/fresh.m3u8" }, "state=${vm.state}")
        gated.gate.complete(Unit)
        Thread.sleep(50)
        assertEquals("https://a.example/fresh.m3u8", vm.state.source?.streamUrl)
        assertEquals(2, gated.calls)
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

    @Test fun allFailedMessageCapsAndFlattensPerProviderReasons() {
        val longReason = "x".repeat(400) + "\nsecond line"
        val errors = linkedMapOf("addon-a" to longReason, "addon-b" to "b broke")
        val message = allFailedMessage(errors, emptyMap()) { it.message ?: "?" }
        val lines = message.lines()
        assertEquals(2, lines.size, message)
        assertEquals(280 + "addon-a: ".length, lines[0].length, lines[0])
        assertTrue("second line" !in lines[0], lines[0])
    }

    @Test fun failedFallbackKeepsSourceAndSurfacesFallbackReasons() {
        val vm = DetailViewModel(app)
        val first = CountingProvider("First", "https://a.example/1.m3u8")
        val second = CountingProvider("Second", "https://b.example/2.m3u8", failuresBeforeSuccess = 99)
        vm.streamProviders = listOf(first, second)
        vm.resolve(MediaType.MOVIE, 42)
        assertTrue(await { vm.state.source != null }, "state=${vm.state}")

        vm.tryProviderFallback(MediaType.MOVIE, 42)
        assertTrue(await { vm.state.fallbackError != null }, "state=${vm.state}")
        assertTrue("Second session expired" in (vm.state.fallbackError ?: ""), "state=${vm.state}")
        // The original source (and its error panel) stays in place.
        assertEquals("https://a.example/1.m3u8", vm.state.source?.streamUrl)
        assertEquals("test-0", vm.state.sourceAddonId)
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
