package com.vayunmathur.camera.platform

import android.graphics.ImageFormat
import android.hardware.camera2.CameraMetadata
import android.os.Looper
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.domain.LensType
import com.vayunmathur.camera.domain.PhysicalLens
import com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection
import com.vayunmathur.camera.platform.camera2.Camera2Driver
import com.vayunmathur.camera.platform.camera2.Camera2Executor
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.CaptureSessionCallback
import com.vayunmathur.camera.platform.camera2.CaptureSessionHandle
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.DeviceCallback
import com.vayunmathur.camera.platform.camera2.DeviceHandle
import com.vayunmathur.camera.platform.camera2.FrameSize
import com.vayunmathur.camera.platform.camera2.RawStillMetadata
import com.vayunmathur.camera.platform.camera2.ResolvedRequestParams
import com.vayunmathur.camera.platform.camera2.ResolvedStillParams
import com.vayunmathur.camera.platform.camera2.StillOutput
import com.vayunmathur.camera.platform.camera2.StillResultCallback
import com.vayunmathur.camera.ui.CameraScreenState
import com.vayunmathur.camera.ui.resolveCaptureHeldValue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies that still/burst captures never trigger mid-capture night-mode or
 * bind-time session rebinds, and that Camera2 executor shutdown waits for the
 * HAL's `DeviceCallback.onClosed` before quitting its handler thread.
 */
@RunWith(AndroidJUnit4::class)
class CaptureRebindDeferralTest {

    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun backLens() =
        PhysicalLens(
            logicalCameraId = "0",
            lensType = LensType.WIDE,
            facing = LensFacing.BACK,
            focalLengthMm35Eq = 24f,
            nominalZoomRatio = 1f,
            fallbackPriority = 0,
            labelKey = "wide",
        )

    private fun screenStateFrom(v: CameraViewModel): CameraScreenState =
        CameraScreenState(
            cameraMode = CameraMode.PHOTO,
            lensFacing = CameraMetadata.LENS_FACING_BACK,
            selectedLens = backLens(),
            availableLenses = listOf(backLens()),
            hasFlashUnit = true,
            flashMode = FlashMode.OFF,
            torchEnabled = false,
            videoCodec = v.videoCodec.value,
            audioInputDevice = v.audioInputDevice.value,
            isRecording = v.isRecording.value,
            recordingDuration = 0L,
            timerCountdown = 0,
            qrResult = null,
            aspectRatio = AspectRatioOption.RATIO_4_3,
            zoomRatio = 1f,
            mirrorFront = v.mirrorFront.value,
            timerDuration = TimerDuration.NONE,
            isCapturing = v.isCapturing.value,
            burstActive = v.burstActive.value,
            burstCount = 0,
            focusLocked = false,
            recordingPaused = false,
            micMuted = false,
            videoSnapshotSupported = false,
            lastCaptureUri = null,
            gridEnabled = false,
            levelEnabled = false,
            roll = 0f,
            blurStrength = 0.5f,
            exposureComp = 0f,
            warmth = 0f,
            shadows = 0f,
            exposureTimeIndex = v.exposureTimeIndex.value,
            manualIsoIndex = v.manualIsoIndex.value,
            isoStops = emptyList(),
            longExposureProgress = 0f,
            longExposureRemaining = "",
            lowLightDetected = v.lowLightDetected.value,
            nightModeActive = v.nightModeActive.value,
            extensionStrength = null,
            sloMoSupported = null,
            highSpeedActive = false,
            photoSessionActive = true,
            analysisStreamActive = true,
            nightExtAvailable = v.nightExtensionUsable.value,
            availableZoomLevels = listOf("1x" to 1f),
            galleryBitmap = null,
            panoSweeping = false,
            panoStitching = false,
            panoDots = emptyList(),
            panoCurrentAngle = 0f,
            panoDirection = 0,
            panoPitch = 0f,
            activeSettingState = mutableStateOf(null),
            maskBitmapState = mutableStateOf(null),
            deviceRotationState = mutableIntStateOf(0),
            bindNightModeActive = v.bindNightModeActive.value,
            bindNightExtAvailable = v.bindNightExtensionUsable.value,
        )

    @Test
    fun onLuminanceIgnoresDarkSamplesWhileCapturing() {
        val v = vm()
        idle()
        v.isCapturingMutable.value = true
        idle()

        repeat(CameraViewModel.NIGHT_DEBOUNCE_FRAMES * 2) { v.onLuminance(5f) }
        idle()

        assertFalse(v.lowLightDetected.value)
        assertFalse(v.nightModeActive.value)
        assertEquals(0, v.lowLumaFrames)

        v.isCapturingMutable.value = false
        idle()
        repeat(CameraViewModel.NIGHT_DEBOUNCE_FRAMES) { v.onLuminance(5f) }
        idle()

        assertTrue(v.lowLightDetected.value)
        assertTrue(v.nightModeActive.value)
    }

    @Test
    fun onLuminanceIgnoresBrightSamplesWhileCapturing() {
        val v = vm()
        idle()
        repeat(CameraViewModel.NIGHT_DEBOUNCE_FRAMES) { v.onLuminance(5f) }
        idle()
        assertTrue(v.lowLightDetected.value)

        v.isCapturingMutable.value = true
        idle()
        repeat(CameraViewModel.NIGHT_DEBOUNCE_FRAMES * 2) { v.onLuminance(120f) }
        idle()

        assertTrue(v.lowLightDetected.value)
        assertEquals(0, v.highLumaFrames)

        v.isCapturingMutable.value = false
        idle()
        repeat(CameraViewModel.NIGHT_DEBOUNCE_FRAMES) { v.onLuminance(120f) }
        idle()

        assertFalse(v.lowLightDetected.value)
    }

    @Test
    fun onLuminanceIgnoresSamplesWhileBurstActive() {
        val v = vm()
        idle()
        v.burstActiveMutable.value = true
        idle()

        repeat(CameraViewModel.NIGHT_DEBOUNCE_FRAMES * 2) { v.onLuminance(5f) }
        idle()

        assertFalse(v.lowLightDetected.value)
        assertEquals(0, v.lowLumaFrames)
    }

    @Test
    fun nightPreviewBindKeyHeldWhileCapturingAndAppliesAfter() {
        val v = vm()
        v.nightExtensionUsableMutable.value = true
        idle()
        assertFalse(v.bindNightModeActive.value)
        assertFalse(screenStateFrom(v).useCamera2NightPreview)
        assertFalse(screenStateFrom(v).useNightPreview)

        v.isCapturingMutable.value = true
        idle()
        v.lowLightDetectedMutable.value = true
        idle()

        // Desired night state flipped, but preview bind keys stay pinned while capturing.
        assertTrue(v.nightModeActive.value)
        assertFalse(v.bindNightModeActive.value)
        assertFalse(screenStateFrom(v).useCamera2NightPreview)
        assertFalse(screenStateFrom(v).useNightPreview)

        // Once the capture finishes, the pending night transition applies cleanly.
        v.isCapturingMutable.value = false
        idle()
        assertTrue(v.bindNightModeActive.value)
        assertTrue(screenStateFrom(v).useCamera2NightPreview)
        assertTrue(screenStateFrom(v).useNightPreview)
    }

    @Test
    fun nightPreviewBindKeyHeldWhenOverriddenOffMidCapture() {
        val v = vm()
        v.nightExtensionUsableMutable.value = true
        v.lowLightDetectedMutable.value = true
        idle()
        assertTrue(v.bindNightModeActive.value)
        assertTrue(screenStateFrom(v).useCamera2NightPreview)

        v.isCapturingMutable.value = true
        idle()
        v.toggleNightModeOverride()
        idle()

        // Moon button immediately updates UI nightModeActive, but the live night session stays bound.
        assertFalse(v.nightModeActive.value)
        assertTrue(v.bindNightModeActive.value)
        assertTrue(screenStateFrom(v).useCamera2NightPreview)

        v.isCapturingMutable.value = false
        idle()
        assertFalse(v.bindNightModeActive.value)
        assertFalse(screenStateFrom(v).useCamera2NightPreview)
    }

    @Test
    fun bindTimeSettingsHeldWhileCapturingAndAppliesAfter() {
        val v = vm()
        idle()
        val initial = v.bindTimeSettings.value
        assertTrue(initial.mirrorFront)

        val usbMic = AudioInputDeviceSelection(deviceId = 7, deviceType = 15, productName = "USB Mic")
        v.isCapturingMutable.value = true
        idle()
        v.mirrorFrontMutable.value = false
        v.audioInputDeviceMutable.value = usbMic
        idle()

        assertEquals(initial, v.bindTimeSettings.value)
        assertTrue(v.deferredBindSettingsPending.value)

        v.isCapturingMutable.value = false
        idle()
        assertFalse(v.bindTimeSettings.value.mirrorFront)
        assertEquals(usbMic, v.bindTimeSettings.value.audioInputDevice)
        assertFalse(v.deferredBindSettingsPending.value)
    }

    @Test
    fun allBindKeysHeldDuringBurstAndAppliedWhenBurstStops() {
        val v = vm()
        idle()
        v.burstActiveMutable.value = true
        idle()

        v.lowLightDetectedMutable.value = true
        v.nightExtensionUsableMutable.value = true
        v.mirrorFrontMutable.value = false
        v.exposureTimeIndexMutable.value = 2
        idle()

        assertFalse(v.bindNightModeActive.value)
        assertFalse(v.bindNightExtensionUsable.value)
        assertTrue(v.bindTimeSettings.value.mirrorFront)
        assertTrue(v.zslCompatible.value)
        assertTrue(v.deferredBindSettingsPending.value)

        v.burstActiveMutable.value = false
        idle()

        assertTrue(v.bindNightModeActive.value)
        assertTrue(v.bindNightExtensionUsable.value)
        assertFalse(v.bindTimeSettings.value.mirrorFront)
        assertFalse(v.zslCompatible.value)
        assertFalse(v.deferredBindSettingsPending.value)
    }

    @Test
    fun resolveCaptureHeldValuePinsSameVsyncFlipUntilCaptureEnds() {
        assertFalse(resolveCaptureHeldValue(desired = true, committed = false, captureInFlight = true))
        assertTrue(resolveCaptureHeldValue(desired = true, committed = false, captureInFlight = false))
        assertTrue(resolveCaptureHeldValue(desired = false, committed = true, captureInFlight = true))
        assertFalse(resolveCaptureHeldValue(desired = false, committed = true, captureInFlight = false))
    }

    @Test
    fun closeAndShutdownWaitsForDeviceOnClosedBeforeQuittingExecutor() {
        val executor = Camera2Executor("CaptureRebindDeferralTest-closeDrain")
        try {
            var deviceCallback: DeviceCallback? = null
            val deviceClosedRequested = CountDownLatch(1)
            val handle =
                object : CaptureSessionHandle {
                    override fun setRepeatingPreview(params: ResolvedRequestParams, target: Surface) {}

                    override fun captureStill(
                        params: ResolvedStillParams,
                        stillTarget: Surface,
                        callback: StillResultCallback,
                    ) {
                        callback.onCompleted(RawStillMetadata())
                    }

                    override fun close() {}
                }
            val device =
                object : DeviceHandle {
                    override val cameraId = "0"

                    override fun createCaptureSession(
                        surfaces: List<Surface>,
                        callback: CaptureSessionCallback,
                    ) = callback.onConfigured(handle)

                    override fun close() {
                        deviceClosedRequested.countDown()
                    }
                }
            val driver =
                object : Camera2Driver {
                    override fun openCamera(cameraId: String, callback: DeviceCallback) {
                        deviceCallback = callback
                        callback.onOpened(device)
                    }

                    override fun createStillOutput(size: FrameSize): StillOutput? = null
                }
            val snapshot =
                CharacteristicsFacade
                    .fromFakeMap(
                        cameraId = "0",
                        zoomRatioRange = Range(1f, 8f),
                        hasFlashUnit = true,
                        sensitivityRange = Range(50, 3200),
                        exposureCompensationEvRange = Range(-2f, 2f),
                        exposureTimeRangeNs = Range(1_000_000L, 1_000_000_000L),
                        sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(1280, 720))),
                        activeArrayWidth = 4000,
                        activeArrayHeight = 3000,
                        exposureCompensationStepEv = 1f / 6f,
                        maxAfRegions = 1,
                        maxAeRegions = 1,
                    ).snapshot

            val session = Camera2Session(driver, executor, snapshot)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            val openedLatch = CountDownLatch(1)
            executor.execute { openedLatch.countDown() }
            assertTrue(openedLatch.await(5, TimeUnit.SECONDS))

            val shutdownCompleted = CountDownLatch(1)
            session.closeAndShutdown(timeoutMs = 5_000L) { shutdownCompleted.countDown() }
            assertTrue(deviceClosedRequested.await(5, TimeUnit.SECONDS))

            // Executor must still be alive so the HAL's async onClosed callback lands cleanly.
            val stillAlive = CountDownLatch(1)
            executor.execute { stillAlive.countDown() }
            assertTrue(stillAlive.await(5, TimeUnit.SECONDS))
            assertFalse(executor.isShutdown)

            // Deliver HAL onClosed on the still-live executor -> executor shuts down immediately.
            val cb = assertNotNull(deviceCallback)
            executor.execute { cb.onClosed() }
            assertTrue(shutdownCompleted.await(5, TimeUnit.SECONDS))
            assertTrue(executor.isShutdown)
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun closeAndShutdownFallsBackOnTimeoutWhenOnClosedNeverFires() {
        val executor = Camera2Executor("CaptureRebindDeferralTest-closeTimeout")
        try {
            val handle =
                object : CaptureSessionHandle {
                    override fun setRepeatingPreview(params: ResolvedRequestParams, target: Surface) {}

                    override fun captureStill(
                        params: ResolvedStillParams,
                        stillTarget: Surface,
                        callback: StillResultCallback,
                    ) {
                        callback.onCompleted(RawStillMetadata())
                    }

                    override fun close() {}
                }
            val device =
                object : DeviceHandle {
                    override val cameraId = "0"

                    override fun createCaptureSession(
                        surfaces: List<Surface>,
                        callback: CaptureSessionCallback,
                    ) = callback.onConfigured(handle)

                    override fun close() {}
                }
            val driver =
                object : Camera2Driver {
                    override fun openCamera(cameraId: String, callback: DeviceCallback) =
                        callback.onOpened(device)

                    override fun createStillOutput(size: FrameSize): StillOutput? = null
                }
            val snapshot =
                CharacteristicsFacade
                    .fromFakeMap(
                        cameraId = "0",
                        zoomRatioRange = Range(1f, 8f),
                        hasFlashUnit = true,
                        sensitivityRange = Range(50, 3200),
                        exposureCompensationEvRange = Range(-2f, 2f),
                        exposureTimeRangeNs = Range(1_000_000L, 1_000_000_000L),
                        sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(1280, 720))),
                        activeArrayWidth = 4000,
                        activeArrayHeight = 3000,
                        exposureCompensationStepEv = 1f / 6f,
                        maxAfRegions = 1,
                        maxAeRegions = 1,
                    ).snapshot

            val session = Camera2Session(driver, executor, snapshot)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            val openedLatch = CountDownLatch(1)
            executor.execute { openedLatch.countDown() }
            assertTrue(openedLatch.await(5, TimeUnit.SECONDS))

            val shutdownCompleted = CountDownLatch(1)
            session.closeAndShutdown(timeoutMs = 50L) { shutdownCompleted.countDown() }
            val armedLatch = CountDownLatch(1)
            executor.execute { armedLatch.countDown() }
            assertTrue(armedLatch.await(5, TimeUnit.SECONDS))
            assertFalse(executor.isShutdown)

            shadowOf(executor.looper).idleFor(java.time.Duration.ofMillis(100))
            assertTrue(shutdownCompleted.await(5, TimeUnit.SECONDS))
            assertTrue(executor.isShutdown)
        } finally {
            executor.shutdown()
        }
    }
}
