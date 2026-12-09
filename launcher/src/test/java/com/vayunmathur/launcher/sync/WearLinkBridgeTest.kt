package com.vayunmathur.launcher.sync

import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.launcher.WearFavorite
import com.vayunmathur.library.wearlink.launcher.WearFavoritesSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WearLinkBridgeTest {

    @Test
    fun `openOnPhone path matches conduit contract`() {
        assertEquals("/launcher/open-on-phone", WearLinkBridge.OPEN_ON_PHONE_PATH)
    }

    @Test
    fun `connected transition publishes real installed count and requests sync when empty`() = runTest {
        val states = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
        var currentSnapshot = WearFavoritesSnapshot()
        val published = mutableListOf<Pair<WearFavoritesSnapshot, Int>>()
        var syncRequests = 0

        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            observeWearLinkConnections(
                states = states,
                loadSnapshot = { currentSnapshot },
                loadInstalledCount = { 14 },
                onPublishWatchState = { snap, count -> published += snap to count },
                onRequestSync = { syncRequests++ },
            )
        }

        // Non-connected states do nothing.
        states.value = WearLinkState.Connecting("Phone")
        assertEquals(0, published.size)
        assertEquals(0, syncRequests)

        // First Connected with empty favorites -> publishes real count 14 AND requests sync.
        states.value = WearLinkState.Connected("Phone")
        assertEquals(1, published.size)
        assertEquals(14, published[0].second)
        assertEquals(1, syncRequests)

        // Duplicate Connected emission does not re-trigger.
        states.value = WearLinkState.Connected("Phone")
        assertEquals(1, published.size)
        assertEquals(1, syncRequests)

        // After disconnect and populated snapshot, reconnect publishes watch state without requestSync.
        states.value = WearLinkState.Unavailable
        currentSnapshot = WearFavoritesSnapshot(
            generatedAtMillis = 5_000L,
            favorites = listOf(WearFavorite("com.example.a", ".A", "App A", 0)),
        )
        states.value = WearLinkState.Connected("Phone")
        assertEquals(2, published.size)
        assertEquals(5_000L, published[1].first.generatedAtMillis)
        assertEquals(14, published[1].second)
        assertEquals(1, syncRequests)

        job.cancel()
    }
}
