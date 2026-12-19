package com.vayunmathur.watch.wear.service

import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.mediacontrols.MediaArtworkPayload
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.domain.boxBlurArgb
import com.vayunmathur.watch.wear.domain.computeBackdropBlurRadius
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun `artwork replay promotes on connect, matches active session and hash, and clears on switch or disconnect`() {
        val tracker = MediaBridgeStateTracker()
        val art1 = MediaArtworkPayload("s1", "hash1", byteArrayOf(1, 2, 3))
        val stateWithArt =
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "s1", title = "Track 1", isPlaying = true, artworkHash = "hash1")),
                activeSessionId = "s1",
                listenerGranted = true,
            )

        // Registration replays both state and artwork while Stopped before Connected status.
        assertFalse(tracker.onArtwork(art1))
        assertNull(tracker.onData(stateWithArt))
        assertNull(tracker.activeArtworkPayload())

        assertEquals(stateWithArt, tracker.onLinkState(WearLinkState.Connected("Pixel 9")))
        assertEquals(art1, tracker.activeArtworkPayload())

        // Track changes to one without artwork: stale art clears immediately even before empty artwork arrives.
        val noArtState =
            stateWithArt.copy(
                sessions = listOf(MediaSessionSnapshot(id = "s1", title = "Track 2", isPlaying = true, artworkHash = "")),
            )
        tracker.onData(noArtState)
        assertNull(tracker.activeArtworkPayload())

        // Switching active session clears artwork until matching session payload arrives.
        val session2State =
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "s2", title = "Pod", isPlaying = true, artworkHash = "hash2")),
                activeSessionId = "s2",
                listenerGranted = true,
            )
        tracker.onData(session2State)
        assertNull(tracker.activeArtworkPayload())

        val art2 = MediaArtworkPayload("s2", "hash2", byteArrayOf(4, 5, 6))
        assertTrue(tracker.onArtwork(art2))
        assertEquals(art2, tracker.activeArtworkPayload())

        // Empty artwork payload clears immediately.
        assertTrue(tracker.onArtwork(null))
        assertNull(tracker.activeArtworkPayload())

        // Disconnect clears artwork too.
        tracker.onArtwork(art2)
        assertEquals(art2, tracker.activeArtworkPayload())
        tracker.onLinkState(WearLinkState.Unavailable)
        assertNull(tracker.activeArtworkPayload())
    }

    @Test
    fun `boxBlurArgb preserves uniform color, smooths sharp edges, and computes bounded radius`() {
        val uniform = IntArray(16 * 16) { 0xFF336699.toInt() }
        val blurredUniform = boxBlurArgb(uniform, width = 16, height = 16, radius = 3)
        assertTrue(blurredUniform.all { it == 0xFF336699.toInt() })

        // Split black/white image blurs smoothly across the center boundary.
        val split = IntArray(16 * 16) { i -> if (i % 16 < 8) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val blurredSplit = boxBlurArgb(split, width = 16, height = 16, radius = 3)
        val midRed = (blurredSplit[8 * 16 + 8] ushr 16) and 0xFF
        assertTrue(midRed in 80..200, "Expected blurred edge channel in 80..200, got $midRed")

        assertEquals(9, computeBackdropBlurRadius(128, 128))
        assertEquals(6, computeBackdropBlurRadius(96, 96))
        assertEquals(2, computeBackdropBlurRadius(16, 16))
    }
}
