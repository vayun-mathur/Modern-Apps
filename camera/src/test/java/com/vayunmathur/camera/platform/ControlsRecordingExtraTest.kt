package com.vayunmathur.camera.platform

import android.graphics.ImageFormat
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.camera.platform.camera2.Camera2Driver
import com.vayunmathur.camera.platform.camera2.Camera2Executor
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.CaptureSessionHandle
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.DeviceCallback
import com.vayunmathur.camera.platform.camera2.DeviceHandle
import com.vayunmathur.camera.platform.camera2.CaptureSessionCallback
import com.vayunmathur.camera.platform.camera2.FrameSize
import com.vayunmathur.camera.platform.camera2.LensCharacteristicsSnapshot
import com.vayunmathur.camera.platform.camera2.ResolvedRequestParams
import com.vayunmathur.camera.platform.camera2.StillOutput
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Camera2 contract: zoom/torch/EV/flash/metering routed to session. */
@RunWith(RobolectricTestRunner::class)
class ControlsRecordingExtraTest {

    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    private class FakeHandle : CaptureSessionHandle {
        val repeating = mutableListOf<ResolvedRequestParams>()
        override fun setRepeatingPreview(params: ResolvedRequestParams, target: Surface) { repeating += params }
        override fun captureStill(params: com.vayunmathur.camera.platform.camera2.ResolvedStillParams, stillTarget: Surface, callback: com.vayunmathur.camera.platform.camera2.StillResultCallback) { callback.onCompleted(com.vayunmathur.camera.platform.camera2.RawStillMetadata()) }
        override fun close() {}
    }
    private class FakeDevice : DeviceHandle {
        override val cameraId: String = "0"
        override fun createCaptureSession(surfaces: List<Surface>, callback: CaptureSessionCallback) { callback.onConfigured(FakeHandle()) }
        override fun close() {}
    }
    private class FakeDriver : Camera2Driver {
        override fun openCamera(cameraId: String, callback: DeviceCallback) { callback.onOpened(FakeDevice()) }
        override fun createStillOutput(size: FrameSize): StillOutput? = null
    }
    internal fun snapshot(
        zoom: Range<Float>? = Range(0.5f, 8f),
        flash: Boolean = true,
        sensitivity: Range<Int>? = Range(50, 6400),
        ev: Range<Float>? = Range(-4f, 4f),
    ): LensCharacteristicsSnapshot = CharacteristicsFacade.fromFakeMap(
        cameraId = "0", zoomRatioRange = zoom, hasFlashUnit = flash,
        sensitivityRange = sensitivity, exposureCompensationEvRange = ev,
        exposureTimeRangeNs = Range(1_000_000L, 1_000_000_000L),
        sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(1920, 1080))),
        activeArrayWidth = 4000, activeArrayHeight = 3000,
        exposureCompensationStepEv = 1f / 6f, maxAfRegions = 1, maxAeRegions = 1,
    ).snapshot

    internal fun fakeSession(executor: Camera2Executor, snap: LensCharacteristicsSnapshot = snapshot()): Camera2Session =
        Camera2Session(FakeDriver(), executor, snap)

    internal fun Camera2Executor.drain() {
        val latch = CountDownLatch(1); execute { latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
    }
    internal fun dirtyTeardownState(v: CameraViewModel) {
        v.isRecordingMutable.value = true; v.recordingPausedMutable.value = true
        v.recordingDurationSecMutable.value = 42; v.timerCountdownMutable.value = 3
        v.isCapturingMutable.value = true; v.photoSessionActiveMutable.value = true
        v.analysisStreamActiveMutable.value = true; v.nightPreviewActiveMutable.value = true
        v.highSpeedActiveMutable.value = true; v.videoSessionActiveMutable.value = true
        v.videoSnapshotSupportedMutable.value = true; v.focusLockedMutable.value = true
    }
    internal fun assertTeardownCleared(v: CameraViewModel) {
        assertFalse(v.isRecording.value); assertFalse(v.recordingPaused.value)
        assertEquals(0L, v.recordingDurationSec.value); assertEquals(0, v.timerCountdown.value)
        assertFalse(v.isCapturing.value); assertFalse(v.photoSessionActive.value)
        assertFalse(v.analysisStreamActive.value); assertFalse(v.nightPreviewActive.value)
        assertFalse(v.highSpeedActive.value); assertFalse(v.videoSessionActive.value)
        assertFalse(v.videoSnapshotSupported.value); assertFalse(v.focusLocked.value)
    }

    @Test fun allControlsRoute() {
        val ex = Camera2Executor("controls"); val s = fakeSession(ex); val v = vm(); v.activeCamera2Session = s
        try { v.setZoomRatio(20f); v.applyExposureCompensation(0.5f); v.flashModeMutable.value = FlashMode.ON; v.applyImageCaptureFlashMode(); v.clearFocusLock(); ex.drain()
            assertEquals(8f, s.controlState.zoomRatio); assertEquals(2f, s.controlState.exposureCompEv, 0.01f); assertEquals(com.vayunmathur.camera.domain.FlashSetting.ON, s.controlState.flashSetting); assertNull(s.controlState.afRegion)
        } finally { ex.shutdown() }
    }
    @Test fun tapFocusWithoutSessionDropped() { val v = vm(); assertFalse(v.tapToFocusAt(0.5f, 0.5f, locked = false)) }

    @Test fun teardownClearsBurstActiveAndSingleCaptureClearsFlagWithoutSession() {
        val v = vm()
        v.burstActiveMutable.value = true
        v.teardownSession()
        assertFalse(v.burstActive.value)

        v.isCapturingMutable.value = true
        v.activeCamera2Session = null
        v.captureSinglePhoto()
        assertFalse(v.isCapturing.value)
    }

    @Test fun modeAndLensSwitchesBlockedWhileCamera2RecordingPending() {
        val v = vm()
        v.cameraModeMutable.value = CameraMode.VIDEO
        v.camera2RecordingMutable.value = true
        v.switchCameraMode(CameraMode.PHOTO)
        assertEquals(CameraMode.VIDEO, v.cameraMode.value)
        val facingBefore = v.lensFacing.value
        v.flipCamera()
        assertEquals(facingBefore, v.lensFacing.value)
    }

    @Test fun startRecordingDoesNotSelfCancelViaTeardown() {
        val v = vm()
        val cm = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSystemService(android.hardware.camera2.CameraManager::class.java)
        val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
        org.robolectric.Shadows.shadowOf(chars).set(
            android.hardware.camera2.CameraCharacteristics.LENS_FACING,
            android.hardware.camera2.CameraMetadata.LENS_FACING_BACK,
        )
        org.robolectric.Shadows.shadowOf(cm).addCamera("0", chars)
        v.cameraModeMutable.value = CameraMode.VIDEO
        v.startRecording()
        assertTrue(v.camera2Recording.value, "startRecording must keep camera2Recording active instead of self-cancelling")
        assertNotNull(v.camera2RecordingState.engine)
        assertTrue(v.camera2RecordingState.startPending)
        v.stopCamera2Recording()
        assertFalse(v.camera2Recording.value)
    }
}
