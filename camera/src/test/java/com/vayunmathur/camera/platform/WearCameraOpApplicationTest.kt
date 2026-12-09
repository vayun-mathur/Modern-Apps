package com.vayunmathur.camera.platform

import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraState
import com.vayunmathur.library.wearlink.camera.WearOpDecision
import com.vayunmathur.library.wearlink.camera.WearOpKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Op application against the camera's mode/zoom seams, via a recording fake control. */
class WearCameraOpApplicationTest {

    private class FakeControls : WearCameraControls {
        val calls = mutableListOf<String>()

        override fun shutter() { calls += "shutter" }
        override fun toggleRecording() { calls += "record" }
        override fun setMode(modeName: String) { calls += "mode:$modeName" }
        override fun setZoom(ratio: Float) { calls += "zoom:$ratio" }
        override fun setFlash(flashName: String) { calls += "flash:$flashName" }
        override fun setTorch(enabled: Boolean) { calls += "torch:$enabled" }
        override fun flipLens() { calls += "flip" }
        override fun setTimer(seconds: Int) { calls += "timer:$seconds" }
    }

    private val idle = WearCameraState(
        mode = "PHOTO",
        zoomPresets = listOf(0.5f, 1f, 2f, 5f),
        zoomMin = 0.5f,
        zoomMax = 10f,
    )

    @Test
    fun shutterRecordModeZoomAndSettingsApply() {
        val controls = FakeControls()
        assertEquals(WearOpDecision.Apply, executeWearOp(WearCameraOp(WearOpKind.SHUTTER), idle, controls))
        assertEquals(
            WearOpDecision.Apply,
            executeWearOp(WearCameraOp(WearOpKind.SET_MODE, mode = "VIDEO"), idle, controls),
        )
        assertEquals(
            WearOpDecision.Apply,
            executeWearOp(WearCameraOp(WearOpKind.SET_ZOOM, zoomRatio = 99f), idle, controls),
        )
        assertEquals(
            WearOpDecision.Apply,
            executeWearOp(WearCameraOp(WearOpKind.ZOOM_PRESET, zoomPresetIndex = 3), idle, controls),
        )
        assertEquals(
            WearOpDecision.Apply,
            executeWearOp(WearCameraOp(WearOpKind.SET_FLASH, flash = "ON"), idle, controls),
        )
        assertEquals(
            WearOpDecision.Apply,
            executeWearOp(WearCameraOp(WearOpKind.SET_TORCH, torch = true), idle, controls),
        )
        assertEquals(
            WearOpDecision.Apply,
            executeWearOp(WearCameraOp(WearOpKind.SET_TIMER, timerSeconds = 10), idle, controls),
        )
        assertEquals(WearOpDecision.Apply, executeWearOp(WearCameraOp(WearOpKind.FLIP_LENS), idle, controls))
        // Zoom clamps to the mirrored device range before it reaches the seam.
        assertEquals(
            listOf("shutter", "mode:VIDEO", "zoom:10.0", "zoom:5.0", "flash:ON", "torch:true", "timer:10", "flip"),
            controls.calls,
        )
    }

    @Test
    fun rejectedOpsNeverReachTheCamera() {
        val controls = FakeControls()
        val recording = idle.copy(recording = true)
        assertTrue(
            executeWearOp(WearCameraOp(WearOpKind.SET_MODE, mode = "VIDEO"), recording, controls)
                is WearOpDecision.Reject,
        )
        assertTrue(
            executeWearOp(WearCameraOp(WearOpKind.SET_MODE, mode = "PANORAMA"), idle, controls)
                is WearOpDecision.Reject,
        )
        assertTrue(
            executeWearOp(WearCameraOp(WearOpKind.SET_TIMER, timerSeconds = 7), idle, controls)
                is WearOpDecision.Reject,
        )
        assertEquals(emptyList(), controls.calls)
    }

    @Test
    fun stalePresetIndexIsANoOpNotACrash() {
        val controls = FakeControls()
        val decision = executeWearOp(WearCameraOp(WearOpKind.ZOOM_PRESET, zoomPresetIndex = 99), idle, controls)
        assertEquals(WearOpDecision.Apply, decision)
        assertEquals(emptyList(), controls.calls)
    }

    @Test
    fun previewOpsDoNotTouchCameraControls() {
        val controls = FakeControls()
        executeWearOp(WearCameraOp(WearOpKind.PREVIEW_START), idle, controls)
        executeWearOp(WearCameraOp(WearOpKind.PREVIEW_STOP), idle, controls)
        assertEquals(emptyList(), controls.calls)
    }

    @Test
    fun slowMoDispatchesToHighSpeedRecordingForBothShutterAndRecordToggle() {
        assertEquals(WearCaptureAction.HIGH_SPEED_RECORD, wearShutterAction(CameraMode.SLOW_MO))
        assertEquals(WearCaptureAction.HIGH_SPEED_RECORD, wearRecordToggleAction(CameraMode.SLOW_MO))

        for (videoMode in listOf(CameraMode.VIDEO, CameraMode.TIMELAPSE, CameraMode.CINEMATIC)) {
            assertEquals(WearCaptureAction.VIDEO_RECORD, wearShutterAction(videoMode), videoMode.name)
            assertEquals(WearCaptureAction.VIDEO_RECORD, wearRecordToggleAction(videoMode), videoMode.name)
        }
        for (stillMode in listOf(CameraMode.PHOTO, CameraMode.PORTRAIT, CameraMode.PANORAMA, CameraMode.PHOTOSPHERE)) {
            assertEquals(WearCaptureAction.PHOTO, wearShutterAction(stillMode), stillMode.name)
        }
    }

    @Test
    fun foregroundGateRejectsCameraOpsWhenClosedOrInSettings() {
        // OPEN_ON_PHONE and PREVIEW_STOP are always allowed.
        assertTrue(shouldAllowWearOp(WearOpKind.OPEN_ON_PHONE, phoneOpen = false, foregroundRoute = null))
        assertTrue(shouldAllowWearOp(WearOpKind.OPEN_ON_PHONE, phoneOpen = true, foregroundRoute = "settings"))
        assertTrue(shouldAllowWearOp(WearOpKind.PREVIEW_STOP, phoneOpen = false, foregroundRoute = null))

        // Camera control + PREVIEW_START require both phoneOpen and camera route.
        val gatedOps = listOf(
            WearOpKind.SHUTTER,
            WearOpKind.RECORD_TOGGLE,
            WearOpKind.PREVIEW_START,
            WearOpKind.SET_MODE,
            WearOpKind.SET_ZOOM,
            WearOpKind.ZOOM_PRESET,
            WearOpKind.SET_FLASH,
            WearOpKind.SET_TORCH,
            WearOpKind.FLIP_LENS,
            WearOpKind.SET_TIMER,
        )
        for (kind in gatedOps) {
            assertTrue(!shouldAllowWearOp(kind, phoneOpen = false, foregroundRoute = "camera"), "$kind closed")
            assertTrue(!shouldAllowWearOp(kind, phoneOpen = true, foregroundRoute = "settings"), "$kind settings")
            assertTrue(!shouldAllowWearOp(kind, phoneOpen = true, foregroundRoute = null), "$kind null route")
            assertTrue(shouldAllowWearOp(kind, phoneOpen = true, foregroundRoute = "camera"), "$kind open+camera")
        }
    }

    @Test
    fun stateDeduplicatorSuppressesUnchangedPayloadsAndAllowsForceOrReset() {
        val dedup = WearStateDeduplicator()
        val first = """{"mode":"PHOTO","phoneOpen":true}""".encodeToByteArray()
        val same = """{"mode":"PHOTO","phoneOpen":true}""".encodeToByteArray()
        val changed = """{"mode":"VIDEO","phoneOpen":true}""".encodeToByteArray()

        assertTrue(dedup.shouldPublish(first))
        dedup.markPublished(first)
        assertTrue(!dedup.shouldPublish(same))
        assertTrue(dedup.shouldPublish(same, force = true))
        assertTrue(dedup.shouldPublish(changed))
        dedup.markPublished(changed)
        assertTrue(!dedup.shouldPublish(changed))

        dedup.reset()
        assertTrue(dedup.shouldPublish(changed))
    }

    @Test
    fun forwardRecordingImageToWearDeliversBorrowedAnalysisFrame() {
        val yBuf = java.nio.ByteBuffer.allocate(16)
        val uBuf = java.nio.ByteBuffer.allocate(4)
        val vBuf = java.nio.ByteBuffer.allocate(4)
        val p0 = org.mockito.Mockito.mock(android.media.Image.Plane::class.java).apply {
            org.mockito.Mockito.`when`(buffer).thenReturn(yBuf)
            org.mockito.Mockito.`when`(rowStride).thenReturn(4)
            org.mockito.Mockito.`when`(pixelStride).thenReturn(1)
        }
        val p1 = org.mockito.Mockito.mock(android.media.Image.Plane::class.java).apply {
            org.mockito.Mockito.`when`(buffer).thenReturn(uBuf)
            org.mockito.Mockito.`when`(rowStride).thenReturn(2)
            org.mockito.Mockito.`when`(pixelStride).thenReturn(1)
        }
        val p2 = org.mockito.Mockito.mock(android.media.Image.Plane::class.java).apply {
            org.mockito.Mockito.`when`(buffer).thenReturn(vBuf)
            org.mockito.Mockito.`when`(rowStride).thenReturn(2)
            org.mockito.Mockito.`when`(pixelStride).thenReturn(1)
        }
        val image = org.mockito.Mockito.mock(android.media.Image::class.java).apply {
            org.mockito.Mockito.`when`(width).thenReturn(4)
            org.mockito.Mockito.`when`(height).thenReturn(4)
            org.mockito.Mockito.`when`(timestamp).thenReturn(123_456L)
            org.mockito.Mockito.`when`(planes).thenReturn(arrayOf(p0, p1, p2))
        }
        var captured: com.vayunmathur.camera.platform.camera2.AnalysisFrame? = null
        forwardRecordingImageToWear(image, rotationDegrees = 90) { captured = it }
        val frame = requireNotNull(captured)
        assertEquals(4, frame.width)
        assertEquals(4, frame.height)
        assertEquals(123_456L, frame.timestampNs)
        assertEquals(90, frame.rotationDegrees)
        assertEquals(3, frame.planes.size)
    }
}
