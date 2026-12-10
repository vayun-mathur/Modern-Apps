package com.vayunmathur.watch.wear.service

import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MediaControlsBridgeTest {
    private val playingState =
        MediaControlsState(
            sessions = listOf(MediaSessionSnapshot(id = "s1", title = "Track 1", isPlaying = true)),
            activeSessionId = "s1",
            listenerGranted = true,
            volume = 8,
            maxVolume = 15,
            generation = 1L,
        )

    @Test
    fun `registration replay before Connected status is promoted instead of dropped`() {
        val tracker = MediaBridgeStateTracker()
        // ConduitRouter.register() delivers cached MSG_ON_DATA before MSG_ON_STATUS(Connected).
        assertNull(tracker.onData(playingState))
        val promoted = tracker.onLinkState(WearLinkState.Connected("Pixel 9"))
        assertEquals(playingState, promoted)
    }

    @Test
    fun `offline registration replay is discarded once non-Connected status arrives`() {
        val tracker = MediaBridgeStateTracker()
        assertNull(tracker.onData(playingState))
        val offline = tracker.onLinkState(WearLinkState.Connecting("Pixel 9"))
        assertEquals(MediaControlsState(), offline)
        // Connecting later must not resurface the stale pre-connect snapshot.
        assertNull(tracker.onLinkState(WearLinkState.Connected("Pixel 9")))
    }

    @Test
    fun `live updates while connected apply immediately and disconnect clears state`() {
        val tracker = MediaBridgeStateTracker()
        assertNull(tracker.onLinkState(WearLinkState.Connected("Pixel 9")))
        assertEquals(playingState, tracker.onData(playingState))

        val cleared = tracker.onLinkState(WearLinkState.Unavailable)
        assertEquals(MediaControlsState(), cleared)

        // Data arriving while known offline is rejected cleanly.
        assertEquals(MediaControlsState(), tracker.onData(playingState))
    }
}
