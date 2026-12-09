package com.vayunmathur.camera.domain


import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.library.wearlink.camera.PreviewFrame
import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraState
import com.vayunmathur.library.wearlink.camera.WearOpDecision
import com.vayunmathur.library.wearlink.camera.WearOpKind
import com.vayunmathur.library.wearlink.camera.clampWearZoom
import com.vayunmathur.library.wearlink.camera.decodeWearCameraOp
import com.vayunmathur.library.wearlink.camera.decodeWearCameraState
import com.vayunmathur.library.wearlink.camera.encodeWearCameraOp
import com.vayunmathur.library.wearlink.camera.encodeWearCameraState
import com.vayunmathur.library.wearlink.camera.planWearCameraOp
import com.vayunmathur.library.wearlink.camera.wearZoomPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearCameraProtocolTest {

    @Test
    fun goldenStateJson() {
        val state = WearCameraState(
            mode = "VIDEO",
            frontLens = true,
            zoomRatio = 2f,
            zoomPresets = listOf(1f, 2f),
            zoomMin = 0.5f,
            zoomMax = 10f,
            flash = "AUTO",
            torch = true,
            timerSeconds = 3,
            recording = true,
            recordingSeconds = 65L,
            previewStreaming = true,
            lastCaptureAtMillis = 7L,
            lastCaptureKind = "PHOTO",
            phoneOpen = true,
        )
        assertEquals(
            """{"mode":"VIDEO","frontLens":true,"zoomRatio":2.0,"zoomPresets":[1.0,2.0],"zoomMin":0.5,""" +
                """"zoomMax":10.0,"flash":"AUTO","torch":true,"timerSeconds":3,"recording":true,""" +
                """"recordingSeconds":65,"previewStreaming":true,"lastCaptureAtMillis":7,"lastCaptureKind":"PHOTO","phoneOpen":true}""",
            encodeWearCameraState(state).decodeToString(),
        )
        // State from an older phone (no phoneOpen on the wire) decodes as
        // closed: the watch must show its open-on-phone button, never a
        // viewfinder it cannot stream.
        val legacy = """{"mode":"PHOTO"}"""
        assertEquals(false, decodeWearCameraState(legacy.encodeToByteArray())?.phoneOpen)
    }

    @Test
    fun goldenOpenOnPhoneOpJson() {
        assertEquals(
            """{"kind":"OPEN_ON_PHONE"}""",
            encodeWearCameraOp(WearCameraOp(WearOpKind.OPEN_ON_PHONE)).decodeToString(),
        )
        assertEquals(
            WearOpDecision.Apply,
            planWearCameraOp(WearCameraOp(WearOpKind.OPEN_ON_PHONE), WearCameraState(phoneOpen = false)),
        )
    }

    @Test
    fun goldenOpJson() {
        val op = WearCameraOp(WearOpKind.SET_ZOOM, zoomRatio = 2.5f)
        assertEquals(
            """{"kind":"SET_ZOOM","zoomRatio":2.5}""",
            encodeWearCameraOp(op).decodeToString(),
        )
    }

    @Test
    fun goldenPreviewFrameHeader() {
        val frame = PreviewFrame.encode(
            sequence = 0x01020304L,
            timestampMillis = 0x05060708L,
            width = 320,
            height = 240,
            rotationDegrees = 90,
            jpeg = byteArrayOf(9, 8, 7),
        )
        assertEquals(
            listOf(
                'W'.code, 'C'.code, 'F'.code, '1'.code,
                1, 2, 3, 4, 5, 6, 7, 8, 1, 64, 0, 240, 0, 90, 0, 0, 9, 8, 7,
            ),
            frame.map { it.toInt() and 0xFF },
        )
        val decoded = PreviewFrame.decode(frame)
        assertNotNull(decoded)
        assertEquals(0x01020304L, decoded.sequence)
        assertEquals(320, decoded.width)
        assertEquals(240, decoded.height)
        assertEquals(90, decoded.rotationDegrees)
        assertTrue(byteArrayOf(9, 8, 7).contentEquals(decoded.jpeg))
    }

    @Test
    fun stateAndOpRoundTripAndMalformedIgnored() {
        val state = WearCameraState(mode = "PORTRAIT", zoomRatio = 1.5f)
        assertEquals(state, decodeWearCameraState(encodeWearCameraState(state)))
        val op = WearCameraOp(WearOpKind.SET_TIMER, timerSeconds = 5)
        assertEquals(op, decodeWearCameraOp(encodeWearCameraOp(op)))
        assertNull(decodeWearCameraState("not json".encodeToByteArray()))
        assertNull(decodeWearCameraOp(byteArrayOf(0)))
        assertNull(PreviewFrame.decode(byteArrayOf(1, 2, 3)))
        assertNull(PreviewFrame.decode(PreviewFrame.encode(1L, 1L, 0, 240, 0, byteArrayOf(1))))
    }

    @Test
    fun planRejectsNonRemoteModesAndRecordingSwitches() {
        val idle = WearCameraState(mode = "PHOTO")
        assertEquals(
            WearOpDecision.Apply,
            planWearCameraOp(WearCameraOp(WearOpKind.SET_MODE, mode = "VIDEO"), idle),
        )
        assertTrue(
            planWearCameraOp(WearCameraOp(WearOpKind.SET_MODE, mode = "PANORAMA"), idle)
                is WearOpDecision.Reject,
        )
        val recording = idle.copy(recording = true)
        assertTrue(
            planWearCameraOp(WearCameraOp(WearOpKind.SET_MODE, mode = "VIDEO"), recording)
                is WearOpDecision.Reject,
        )
        assertTrue(
            planWearCameraOp(WearCameraOp(WearOpKind.FLIP_LENS), recording) is WearOpDecision.Reject,
        )
        // Shutter/record and torch stay live while recording.
        assertEquals(WearOpDecision.Apply, planWearCameraOp(WearCameraOp(WearOpKind.RECORD_TOGGLE), recording))
        assertEquals(
            WearOpDecision.Apply,
            planWearCameraOp(WearCameraOp(WearOpKind.SET_TORCH, torch = true), recording),
        )
    }

    @Test
    fun planValidatesFlashTimerAndZoomLock() {
        val state = WearCameraState(mode = "PHOTO")
        assertEquals(
            WearOpDecision.Apply,
            planWearCameraOp(WearCameraOp(WearOpKind.SET_FLASH, flash = "AUTO"), state),
        )
        assertTrue(
            planWearCameraOp(WearCameraOp(WearOpKind.SET_FLASH, flash = "STROBE"), state)
                is WearOpDecision.Reject,
        )
        assertTrue(
            planWearCameraOp(WearCameraOp(WearOpKind.SET_TIMER, timerSeconds = 7), state)
                is WearOpDecision.Reject,
        )
        val pano = state.copy(mode = "PANORAMA")
        assertTrue(
            planWearCameraOp(WearCameraOp(WearOpKind.SET_ZOOM, zoomRatio = 2f), pano)
                is WearOpDecision.Reject,
        )
    }

    @Test
    fun zoomClampAndPresetLookup() {
        val state = WearCameraState(zoomRatio = 1f, zoomPresets = listOf(0.5f, 1f, 2f), zoomMin = 0.5f, zoomMax = 10f)
        assertEquals(10f, clampWearZoom(99f, state))
        assertEquals(0.5f, clampWearZoom(0.1f, state))
        assertEquals(1f, clampWearZoom(Float.NaN, state))
        assertEquals(2f, wearZoomPreset(state, 2))
        assertNull(wearZoomPreset(state, 5))

        // Inverted or non-finite bounds never throw or return NaN/Infinity.
        val inverted = state.copy(zoomMin = 5f, zoomMax = 1f)
        assertEquals(3f, clampWearZoom(3f, inverted))
        assertEquals(1f, clampWearZoom(0.2f, inverted))
        assertEquals(5f, clampWearZoom(9f, inverted))

        val nanBounds = state.copy(zoomRatio = 2f, zoomMin = Float.NaN, zoomMax = 10f)
        assertEquals(2f, clampWearZoom(3f, nanBounds))
        val infBounds = state.copy(zoomRatio = Float.NaN, zoomMin = 1f, zoomMax = Float.POSITIVE_INFINITY)
        assertEquals(1f, clampWearZoom(3f, infBounds))
    }

    @Test
    fun storeMirrorsStateAndDropsStaleFrames() {
        val store = WearCameraStore()
        val first = WearCameraState(mode = "VIDEO", zoomRatio = 2f, recording = true, recordingSeconds = 12L)
        store.applyState(first)
        assertEquals(first, store.state.value)
        // Mirroring replaces wholesale — nothing merges or lingers.
        val second = WearCameraState(mode = "PHOTO")
        store.applyState(second)
        assertEquals(second, store.state.value)

        val frame1 = PreviewFrame.encode(1L, 1L, 320, 240, 0, byteArrayOf(1))
        val frame2 = PreviewFrame.encode(2L, 2L, 320, 240, 90, byteArrayOf(2))
        assertTrue(store.applyPreviewFrame(frame1))
        assertTrue(store.applyPreviewFrame(frame2))
        assertTrue(byteArrayOf(2).contentEquals(store.previewJpeg.value!!))
        assertEquals(90, store.previewRotation.value)
        // Stale and replayed sequences never replace the newest frame.
        assertFalse(store.applyPreviewFrame(frame1))
        assertFalse(store.applyPreviewFrame(frame2))
        assertEquals(2L, store.droppedStaleFrames)
        assertFalse(store.applyPreviewFrame(byteArrayOf(0, 1, 2)))

        store.applyThumbnail(byteArrayOf(5, 6))
        assertTrue(byteArrayOf(5, 6).contentEquals(store.thumbnailJpeg.value!!))
        store.applyThumbnail(ByteArray(0))
        assertTrue(byteArrayOf(5, 6).contentEquals(store.thumbnailJpeg.value!!))
    }

    @Test
    fun streamingStopClearsLiveFrameButKeepsMirroredStateAndSequenceGuard() {
        val store = WearCameraStore()
        store.setLinkConnected(true)
        store.applyState(WearCameraState(mode = "PHOTO", previewStreaming = true))
        val frame7 = PreviewFrame.encode(7L, 7L, 320, 240, 90, byteArrayOf(7))
        assertTrue(store.applyPreviewFrame(frame7))
        assertTrue(byteArrayOf(7).contentEquals(store.previewJpeg.value!!))
        assertEquals(90, store.previewRotation.value)

        // The phone reports it stopped streaming (e.g. the watch left the
        // viewfinder and PREVIEW_STOP landed): the frozen frame is stale,
        // not live, and must leave the viewfinder. Mirrored state stays.
        store.applyState(WearCameraState(mode = "PHOTO", previewStreaming = false))
        assertNull(store.previewJpeg.value)
        assertEquals(0, store.previewRotation.value)
        assertEquals("PHOTO", store.state.value.mode)

        // A late/replayed frame from the stopped stream must not resurrect
        // the cleared frame; only a newer sequence may.
        assertFalse(store.applyPreviewFrame(frame7))
        assertNull(store.previewJpeg.value)
        assertEquals(1L, store.droppedStaleFrames)

        // Streaming resumes: the next sequence is shown with its own rotation.
        store.applyState(WearCameraState(mode = "PHOTO", previewStreaming = true))
        val frame8 = PreviewFrame.encode(8L, 8L, 320, 240, 0, byteArrayOf(8))
        assertTrue(store.applyPreviewFrame(frame8))
        assertTrue(byteArrayOf(8).contentEquals(store.previewJpeg.value!!))
        assertEquals(0, store.previewRotation.value)
    }

    @Test
    fun linkDownClearsLiveFrameButKeepsMirroredState() {
        val store = WearCameraStore()
        store.applyState(WearCameraState(mode = "VIDEO"))
        store.applyPreviewFrame(PreviewFrame.encode(3L, 1L, 320, 240, 0, byteArrayOf(1)))
        store.setLinkConnected(true)
        assertEquals(true, store.linkConnected.value)
        store.setLinkConnected(false)
        assertNull(store.previewJpeg.value)
        assertEquals("VIDEO", store.state.value.mode)
    }
}
