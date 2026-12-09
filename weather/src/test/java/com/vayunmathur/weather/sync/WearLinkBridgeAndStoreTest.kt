package com.vayunmathur.weather.sync

import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.weather.data.WearWeatherStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WearLinkBridgeAndStoreTest {
    private fun snapshot(
        generatedAt: Long,
        fetchedAt: Long = generatedAt,
        count: Int = 1,
    ) = WearWeatherSnapshot(
        generatedAtMillis = generatedAt,
        fetchedAtMillis = fetchedAt,
        locations =
            (1..count).map { i ->
                WearWeatherLocation(
                    locationId = i.toLong(),
                    name = "City $i",
                    isPrimary = i == 1,
                    fetchedAtMillis = fetchedAt,
                )
            },
    )

    @Test
    fun shouldRequestSyncWhenEmptyOrStaleAndSkipsWhenFresh() {
        val now = 1_784_124_000_000L
        val staleMs = WearLinkBridge.STALE_SNAPSHOT_MS

        assertTrue(shouldRequestSync(WearWeatherSnapshot(), now))
        assertTrue(shouldRequestSync(WearWeatherSnapshot(generatedAtMillis = now, locations = emptyList()), now))
        // Stale by fetchedAtMillis even when generatedAtMillis is fresh
        assertTrue(shouldRequestSync(snapshot(generatedAt = now, fetchedAt = now - staleMs - 1L), now))
        // Legacy snapshot (fetchedAtMillis == 0) falls back to generatedAtMillis
        assertTrue(shouldRequestSync(snapshot(generatedAt = now - staleMs, fetchedAt = 0L), now))
        assertFalse(shouldRequestSync(snapshot(generatedAt = now - 60_000L, fetchedAt = 0L), now))
        // Fresh fetchedAtMillis
        assertFalse(shouldRequestSync(snapshot(generatedAt = now, fetchedAt = now - 60_000L), now))
    }

    @Test
    fun observeClientStatePublishesWatchStateAndRequestsSyncOnConnected() =
        runTest(UnconfinedTestDispatcher()) {
            val now = 1_784_124_000_000L
            val state = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
            var current = WearWeatherSnapshot()
            val published = mutableListOf<WearWeatherSnapshot>()
            var syncRequests = 0

            val job =
                observeClientState(
                    stateFlow = state,
                    scope = this,
                    currentSnapshot = { current },
                    nowMillis = { now },
                    onPublishWatchState = { published += it },
                    onRequestSync = {
                        syncRequests++
                        true
                    },
                )

            // Non-connected transitions do nothing
            state.value = WearLinkState.Connecting("Phone")
            assertEquals(0, published.size)
            assertEquals(0, syncRequests)

            // Transition to Connected with empty snapshot -> publishes watch state AND requests sync
            state.value = WearLinkState.Connected("Phone")
            assertEquals(1, published.size)
            assertEquals(1, syncRequests)

            // Duplicate Connected emission does not re-trigger
            state.value = WearLinkState.Connected("Phone 2")
            assertEquals(1, published.size)
            assertEquals(1, syncRequests)

            // Disconnect then reconnect with FRESH snapshot -> publishes watch state, does NOT request sync
            current = snapshot(generatedAt = now, fetchedAt = now - 60_000L)
            state.value = WearLinkState.Unavailable
            state.value = WearLinkState.Connected("Phone")
            assertEquals(2, published.size)
            assertEquals(current, published.last())
            assertEquals(1, syncRequests)

            // Disconnect then reconnect with STALE snapshot -> publishes watch state AND requests sync
            current = snapshot(generatedAt = now, fetchedAt = now - WearLinkBridge.STALE_SNAPSHOT_MS - 1_000L)
            state.value = WearLinkState.Connecting("Phone")
            state.value = WearLinkState.Connected("Phone")
            assertEquals(3, published.size)
            assertEquals(2, syncRequests)

            job.cancel()
        }

    @Test
    fun wearWeatherStoreEnforcesMonotonicGeneratedAtAndPersistsAtomically() {
        val dir = Files.createTempDirectory("wear-store-test").toFile()
        try {
            val file = File(dir, "wear-weather-snapshot.json")
            var updates = 0
            var watchStatePublishes = 0
            val store =
                WearWeatherStore(
                    file = file,
                    onUpdated = { updates++ },
                    onPublishWatchState = { watchStatePublishes++ },
                )

            val newer = snapshot(generatedAt = 2_000L, count = 2)
            assertTrue(store.setSnapshot(newer))
            assertEquals(newer, store.snapshot.value)
            assertEquals(1, updates)
            assertEquals(1, watchStatePublishes)

            // Stale snapshot (lower generatedAtMillis) is rejected; disk & state unchanged
            val older = snapshot(generatedAt = 1_500L, count = 1)
            assertFalse(store.setSnapshot(older))
            assertEquals(newer, store.snapshot.value)
            assertEquals(1, updates)
            assertEquals(1, watchStatePublishes)

            // Reloading from disk recovers the exact newer snapshot and leaves no temp files
            val reloaded =
                WearWeatherStore(
                    file = file,
                    onUpdated = {},
                    onPublishWatchState = {},
                )
            assertEquals(newer, reloaded.snapshot.value)
            assertEquals(listOf("wear-weather-snapshot.json"), dir.list()?.toList())

            // Empty snapshot with higher timestamp clears stale cities
            val cleared = WearWeatherSnapshot(generatedAtMillis = 3_000L, locations = emptyList())
            assertTrue(store.setSnapshot(cleared))
            assertTrue(store.snapshot.value.locations.isEmpty())
            assertEquals(2, updates)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun wearWeatherStoreSynchronizesConcurrentMutations() {
        val dir = Files.createTempDirectory("wear-store-concurrent").toFile()
        try {
            val file = File(dir, "wear-weather-snapshot.json")
            val store =
                WearWeatherStore(
                    file = file,
                    onUpdated = {},
                    onPublishWatchState = {},
                )
            val start = CountDownLatch(1)
            val threads =
                (1..8).map { t ->
                    thread {
                        start.await()
                        for (i in 1..25) {
                            val ts = (i * 10L) + t
                            store.setSnapshot(snapshot(generatedAt = ts, count = 1))
                        }
                    }
                }
            start.countDown()
            threads.forEach { it.join() }

            val reloaded = WearWeatherStore(file = file, onUpdated = {}, onPublishWatchState = {})
            // Memory and disk must agree on the highest applied timestamp
            assertEquals(258L, store.snapshot.value.generatedAtMillis)
            assertEquals(store.snapshot.value, reloaded.snapshot.value)
        } finally {
            dir.deleteRecursively()
        }
    }
}
