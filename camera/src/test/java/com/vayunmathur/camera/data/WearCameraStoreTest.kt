package com.vayunmathur.camera.data

import com.vayunmathur.library.wearlink.camera.PreviewFrame
import com.vayunmathur.library.wearlink.camera.WearCameraState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearCameraStoreTest {

    @Test
    fun awaitingWindowStartsOnceAndRepublicationDoesNotRestartIt() {
        var now = 1_000L
        val store = WearCameraStore { now }
        store.setLinkConnected(true)
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))
        assertEquals(1_000L, store.awaitingPreviewSinceMillis.value)

        // The phone republishes the same state every 250 ms; the wait
        // window must keep running from the first sight, not restart.
        now = 2_500L
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))
        assertEquals(1_000L, store.awaitingPreviewSinceMillis.value)

        // Phone closes: no longer waiting, whatever arrives later.
        now = 3_000L
        store.applyState(WearCameraState(phoneOpen = false))
        assertNull(store.awaitingPreviewSinceMillis.value)
    }

    @Test
    fun frameArrivalEndsAwaitingAndStampsFrameTime() {
        var now = 1_000L
        val store = WearCameraStore { now }
        store.setLinkConnected(true)
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))
        now = 1_400L
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(1L, 10L, 320, 240, 0, byteArrayOf(1))))
        assertNull(store.awaitingPreviewSinceMillis.value)
        assertEquals(1_400L, store.lastPreviewFrameAtMillis.value)

        // Streaming stops: the held frame leaves and a fresh short grace
        // window (not an indefinite wait) starts for the stream to resume.
        now = 2_000L
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = false))
        assertNull(store.previewJpeg.value)
        assertNull(store.lastPreviewFrameAtMillis.value)
        assertEquals(2_000L, store.awaitingPreviewSinceMillis.value)
    }

    @Test
    fun restartedPhoneSequenceWithNewerTimestampIsAccepted() {
        val store = WearCameraStore { 5_000L }
        store.setLinkConnected(true)
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))
        // A long-lived phone stream reaches a high sequence.
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(400L, 900L, 320, 240, 0, byteArrayOf(4))))
        // Phone process dies and restarts: its sequence starts low again
        // while frame timestamps move forward. Those frames must land —
        // dropping them as stale is what froze the watch on no frame.
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(1L, 950L, 320, 240, 0, byteArrayOf(1))))
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(2L, 960L, 320, 240, 0, byteArrayOf(2))))
        assertTrue(byteArrayOf(2).contentEquals(store.previewJpeg.value!!))
        // A replay of the pre-restart stream keeps its old timestamp and
        // is still stale, as is a duplicate of the newest frame.
        assertFalse(store.applyPreviewFrame(PreviewFrame.encode(400L, 900L, 320, 240, 0, byteArrayOf(4))))
        assertFalse(store.applyPreviewFrame(PreviewFrame.encode(2L, 960L, 320, 240, 0, byteArrayOf(2))))
        assertEquals(2L, store.droppedStaleFrames)
    }

    @Test
    fun linkReconnectReplayRestartsAwaitingWindow() {
        var now = 1_000L
        val store = WearCameraStore { now }
        // Registration replay delivers the cached state before the link
        // status: the wait window starts, then the link drop clears it.
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))
        assertEquals(1_000L, store.awaitingPreviewSinceMillis.value)
        store.setLinkConnected(false)
        assertNull(store.awaitingPreviewSinceMillis.value)
        assertNull(store.previewJpeg.value)

        // Reconnect with the phone still reported open earns a fresh
        // window for the re-requested stream to deliver a frame.
        now = 9_000L
        store.setLinkConnected(true)
        assertEquals(9_000L, store.awaitingPreviewSinceMillis.value)
    }
}
