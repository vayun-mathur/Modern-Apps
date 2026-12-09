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

    @Test
    fun timestamp32BitRolloverAndHighBitFirstFrameAreAccepted() {
        val store = WearCameraStore { 5_000L }
        store.setLinkConnected(true)
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))

        // First frame with bit 31 set (phone up > 24.85 days): must be accepted.
        val highBitTs = 0x9A7E_C800L
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(1L, highBitTs, 320, 240, 0, byteArrayOf(1))))

        // Frame just before 32-bit unsigned wrap (49.7 days).
        val beforeWrap = 0xFFFF_FFF0L
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(2L, beforeWrap, 320, 240, 0, byteArrayOf(2))))

        // Frame just after 32-bit wrap: signed difference (+32 ms) is forward.
        val afterWrap = 0x0000_0010L
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(3L, afterWrap, 320, 240, 0, byteArrayOf(3))))
        assertTrue(byteArrayOf(3).contentEquals(store.previewJpeg.value!!))

        // Late frame from before the rollover is rejected as stale.
        assertFalse(store.applyPreviewFrame(PreviewFrame.encode(4L, beforeWrap, 320, 240, 0, byteArrayOf(4))))
        assertEquals(1L, store.droppedStaleFrames)

        // Restarted phone stream across rollover (lower seq, wrapped-newer ts) is accepted.
        assertTrue(store.applyPreviewFrame(PreviewFrame.encode(1L, 0x0000_0050L, 320, 240, 0, byteArrayOf(5))))
        assertTrue(byteArrayOf(5).contentEquals(store.previewJpeg.value!!))
    }

    @Test
    fun refreshAwaitingOnResumeAndOpenOnPhoneRequestedResetWaitWindow() {
        var now = 1_000L
        val store = WearCameraStore { now }
        store.setLinkConnected(true)
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = false))
        assertEquals(1_000L, store.awaitingPreviewSinceMillis.value)

        // After sleeping 60 s, returning to STARTED refreshes the wait window.
        now = 61_000L
        store.refreshAwaitingOnResume()
        assertEquals(61_000L, store.awaitingPreviewSinceMillis.value)

        // Tapping "Open in phone" while phoneOpen is true refreshes the wait window too.
        now = 70_000L
        store.onOpenOnPhoneRequested()
        assertEquals(70_000L, store.awaitingPreviewSinceMillis.value)

        // Once a frame is held, neither helper clobbers the live state.
        store.applyPreviewFrame(PreviewFrame.encode(1L, 100L, 320, 240, 0, byteArrayOf(9)))
        assertNull(store.awaitingPreviewSinceMillis.value)
        now = 80_000L
        store.refreshAwaitingOnResume()
        store.onOpenOnPhoneRequested()
        assertNull(store.awaitingPreviewSinceMillis.value)
    }

    @Test
    fun concurrentStoreMutationsAreThreadSafe() {
        val store = WearCameraStore { 1_000L }
        store.setLinkConnected(true)
        store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))
        val threads = List(4) { worker ->
            Thread {
                for (i in 1..200) {
                    val seq = (worker * 200 + i).toLong()
                    store.applyPreviewFrame(PreviewFrame.encode(seq, seq * 10L, 320, 240, 0, byteArrayOf(i.toByte())))
                    store.applyState(WearCameraState(phoneOpen = true, previewStreaming = true))
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(store.previewJpeg.value != null)
    }
}
