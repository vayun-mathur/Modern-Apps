package com.vayunmathur.camera.platform.camera2

import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.util.Range
import android.util.Size
import android.view.Surface
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Session-logic tests over a fake driver: Robolectric's Camera2 shadows
 * cannot drive a real session, so the open/configure/stream sequence, the
 * generation-token drop of stale callbacks, and up-front stream validation
 * are verified here against recorded fake calls.
 */
@RunWith(RobolectricTestRunner::class)
class Camera2SessionTest {

    private class FakeSessionHandle : CaptureSessionHandle {
        val repeating = mutableListOf<ResolvedRequestParams>()
        @Volatile var previewCallback: PreviewResultCallback? = null
        var closed = false
        override fun setRepeatingPreview(params: ResolvedRequestParams, target: Surface) {
            repeating += params
        }
        override fun setRepeatingStreaming(
            params: ResolvedRequestParams,
            targets: List<Surface>,
            callback: PreviewResultCallback?,
        ) {
            previewCallback = callback
            if (targets.isNotEmpty()) setRepeatingPreview(params, targets.first())
        }
        override fun captureStill(
            params: ResolvedStillParams,
            stillTarget: Surface,
            callback: StillResultCallback,
        ) {
            callback.onCompleted(RawStillMetadata())
        }
        override fun close() { closed = true }
    }

    private class FakeDeviceHandle(
        override val cameraId: String = "0",
        private val sessionHandle: FakeSessionHandle = FakeSessionHandle(),
        private val failConfigure: Boolean = false,
    ) : DeviceHandle {
        var sessionCallback: CaptureSessionCallback? = null
        var closed = false
        /** Models the HAL's async close completion; null withholds it. */
        var onClosedHook: (() -> Unit)? = null
        val sessionHandleRef: FakeSessionHandle get() = sessionHandle
        override fun createCaptureSession(
            surfaces: List<Surface>,
            callback: CaptureSessionCallback,
        ) {
            sessionCallback = callback
            if (failConfigure) callback.onConfigureFailed()
            else callback.onConfigured(sessionHandle)
        }
        override fun close() {
            closed = true
            onClosedHook?.invoke()
        }
    }

    private class FakeDriver(
        val device: FakeDeviceHandle = FakeDeviceHandle(),
        private val failConfigure: Boolean = false,
    ) : Camera2Driver {
        var openedCameraId: String? = null
        var openCount: Int = 0
        var deviceCallback: DeviceCallback? = null
        override fun openCamera(cameraId: String, callback: DeviceCallback) {
            openedCameraId = cameraId
            openCount++
            deviceCallback = callback
            val handed = if (failConfigure) {
                FakeDeviceHandle(cameraId, failConfigure = true)
            } else {
                device
            }
            // Android delivers onClosed for a closed device; wire it here
            // unless a test withholds it by clearing the hook.
            handed.onClosedHook = { callback.onClosed() }
            callback.onOpened(handed)
        }
        override fun createStillOutput(size: FrameSize): StillOutput? = null
    }

    private fun snapshot(
        previewSizes: List<Size> = listOf(Size(1920, 1080), Size(1280, 720)),
        zoomRatioRange: Range<Float>? = Range(1f, 10f),
    ): LensCharacteristicsSnapshot = CharacteristicsFacade.fromFakeMap(
        cameraId = "0",
        zoomRatioRange = zoomRatioRange,
        hasFlashUnit = true,
        exposureCompensationEvRange = Range(-4f, 4f),
        sizesByFormat = mapOf(ImageFormat.PRIVATE to previewSizes),
        activeArrayWidth = 4000,
        activeArrayHeight = 3000,
        exposureCompensationStepEv = 1f / 6f,
        maxAfRegions = 1,
        maxAeRegions = 1,
    ).snapshot

    private class RecordingListener : Camera2Session.Listener {
        val states = mutableListOf<SessionState>()
        val errors = mutableListOf<String>()
        val streamingSizes = mutableListOf<FrameSize>()
        override fun onStateChanged(state: SessionState) { states += state }
        override fun onError(message: String) { errors += message }
        override fun onStreaming(previewSize: FrameSize) { streamingSizes += previewSize }
    }

    /** Runs [block] after posting a barrier behind the session's queued work. */
    private fun Camera2Executor.drain() {
        val latch = CountDownLatch(1)
        execute { latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS), "executor did not drain")
    }

    private fun newSession(
        driver: Camera2Driver,
        executor: Camera2Executor,
        listener: RecordingListener = RecordingListener(),
        snap: LensCharacteristicsSnapshot = snapshot(),
    ): Camera2Session = Camera2Session(driver, executor, snap, listener = listener)

    @Test fun openConfigureStreamSequence() {
        val executor = Camera2Executor("Camera2SessionTest-seq")
        try {
            val driver = FakeDriver()
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener)
            val surface = mock(Surface::class.java)

            session.open("0", surface, FrameSize(1280, 720))
            executor.drain()

            assertEquals("0", driver.openedCameraId)
            assertEquals(SessionState.STREAMING, session.state)
            assertEquals(listOf(FrameSize(1280, 720)), listener.streamingSizes)
            // Initial repeating request carries the default controls.
            val handle = driver.device.sessionHandleRef
            assertEquals(1, handle.repeating.size)
            val params = handle.repeating.single()
            assertEquals(1f, params.zoomRatio)
            assertEquals(CameraMetadata.FLASH_MODE_OFF, params.flashMode)
            assertEquals(0, params.aeExposureCompensationSteps)

            // Control changes re-issue the repeating request resolved.
            session.setZoomRatio(2f)
            session.setTorch(true)
            executor.drain()
            assertTrue(handle.repeating.size >= 3)
            val zoomed = handle.repeating[1]
            assertEquals(2f, zoomed.zoomRatio)
            val torched = handle.repeating.last()
            assertEquals(CameraMetadata.FLASH_MODE_TORCH, torched.flashMode)

            // Tap metering resolves to regions in the last repeating request.
            session.tapToFocus(0.5f, 0.5f)
            executor.drain()
            val metered = handle.repeating.last()
            assertTrue(metered.meteringActive)
            assertEquals(1, metered.afRegions.size)
            assertEquals(1, metered.aeRegions.size)

            session.close()
            executor.drain()
            assertEquals(SessionState.CLOSED, session.state)
            assertTrue(handle.closed)
            assertTrue(driver.device.closed)
        } finally {
            executor.shutdown()
        }
    }

    @Test fun unsupportedStreamFailsBeforeOpeningDevice() {
        val executor = Camera2Executor("Camera2SessionTest-nostream")
        try {
            val driver = FakeDriver()
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener, snapshot(previewSizes = emptyList()))
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()

            // Validation happens up front: the HAL was never opened.
            assertEquals(null, driver.openedCameraId)
            assertEquals(SessionState.CLOSED, session.state)
            assertEquals(1, listener.errors.size)
            assertTrue(listener.errors.single().contains("no supported preview sizes"))
        } finally {
            executor.shutdown()
        }
    }

    @Test fun unlistedSizeSubstitutesDeterministically() {
        val executor = Camera2Executor("Camera2SessionTest-substitute")
        try {
            val driver = FakeDriver()
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener)
            session.open("0", mock(Surface::class.java), FrameSize(1600, 900))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)
            assertEquals(listOf(FrameSize(1920, 1080)), listener.streamingSizes)
            assertEquals(FrameSize(1920, 1080), session.currentPreviewSize())
        } finally {
            executor.shutdown()
        }
    }

    @Test fun configureFailureReturnsToClosedWithError() {
        val executor = Camera2Executor("Camera2SessionTest-cfgfail")
        try {
            val driver = FakeDriver(failConfigure = true)
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()

            assertEquals(SessionState.CLOSED, session.state)
            assertTrue(listener.errors.any { it.contains("configure failed") })
            assertTrue(listener.streamingSizes.isEmpty())
        } finally {
            executor.shutdown()
        }
    }

    @Test fun staleGenerationCallbacksAreDropped() {
        val executor = Camera2Executor("Camera2SessionTest-stale")
        try {
            // Driver that captures the callback without firing it, so the
            // test can deliver the open completion after teardown began.
            var pendingCallback: DeviceCallback? = null
            val driver = object : Camera2Driver {
                override fun openCamera(cameraId: String, callback: DeviceCallback) {
                    pendingCallback = callback
                }
                override fun createStillOutput(size: FrameSize): StillOutput? = null
            }
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.OPENING, session.state)

            session.close()
            executor.drain()
            assertEquals(SessionState.CLOSED, session.state)

            // The stale onOpened arrives late: its device must be closed and
            // the machine must stay CLOSED (no resurrection).
            val lateDevice = FakeDeviceHandle()
            pendingCallback!!.onOpened(lateDevice)
            executor.drain()
            assertEquals(SessionState.CLOSED, session.state)
            assertTrue(lateDevice.closed, "stale device handle must be closed")
            assertFalse(lateDevice.sessionHandleRef.repeating.isNotEmpty())
        } finally {
            executor.shutdown()
        }
    }

    @Test fun closeIsIdempotent() {
        val executor = Camera2Executor("Camera2SessionTest-close")
        try {
            val driver = FakeDriver()
            val session = newSession(driver, executor)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            session.close()
            session.close()
            executor.drain()
            assertEquals(SessionState.CLOSED, session.state)
            // Reopening after close stays closed (terminal ownership).
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            // A closed session may be re-opened only from CLOSED — which is
            // exactly its state — so a fresh open is legal and streams again.
            assertEquals(SessionState.STREAMING, session.state)
        } finally {
            executor.shutdown()
        }
    }

    /**
     * Regression (resume-after-background): the pause surface bounce is
     * close() followed immediately by open() on the *same* session, while
     * the HAL has only initiated — not completed — the old device's close.
     * The reopen must be parked until that device's onClosed; issuing
     * openCamera earlier is the first-attempt resume failure (and a later
     * manual Retry, on a fresh session, always worked). Before the fix the
     * second openCamera was issued as soon as its executor task ran.
     */
    @Test fun reopenIsDeferredUntilPreviousDeviceClosed() {
        val executor = Camera2Executor("Camera2SessionTest-reopen-deferred")
        try {
            val driver = FakeDriver()
            val session = newSession(driver, executor)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)
            assertEquals(1, driver.openCount)

            // Withhold the HAL's close completion, as on a real resume
            // where onClosed has not been delivered yet.
            driver.device.onClosedHook = null
            session.close()
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()

            // Session is locally CLOSED but no new openCamera may exist yet.
            assertEquals(SessionState.CLOSED, session.state)
            assertEquals(1, driver.openCount)

            // The old device finishes closing: the parked open is issued.
            driver.deviceCallback!!.onClosed()
            executor.drain()
            assertEquals(2, driver.openCount)
            assertEquals(SessionState.STREAMING, session.state)
        } finally {
            executor.shutdown()
        }
    }

    /**
     * Transient configure failure: the session must release the device
     * and its capture session and return to CLOSED, so the next open
     * (surface re-available / resume / holder retry) can succeed on the
     * same session object instead of being silently dropped because the
     * machine is stuck in OPEN after CONFIGURE_FAILED.
     */
    @Test fun configureFailureReleasesDeviceAndReopenSucceeds() {
        val executor = Camera2Executor("Camera2SessionTest-cfg-retry")
        try {
            var failConfigure = true
            var openCount = 0
            val devices = mutableListOf<FakeDeviceHandle>()
            var lastCallback: DeviceCallback? = null
            val driver = object : Camera2Driver {
                override fun openCamera(cameraId: String, callback: DeviceCallback) {
                    openCount++
                    lastCallback = callback
                    val handed = FakeDeviceHandle(cameraId, failConfigure = failConfigure)
                    devices += handed
                    handed.onClosedHook = { callback.onClosed() }
                    callback.onOpened(handed)
                }
                override fun createStillOutput(size: FrameSize): StillOutput? = null
            }
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertTrue(listener.errors.any { it.contains("configure failed") })
            assertEquals(SessionState.CLOSED, session.state)
            assertTrue(devices.single().closed, "failed configure must close the device")

            failConfigure = false
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(2, openCount)
            assertEquals(SessionState.STREAMING, session.state)
        } finally {
            executor.shutdown()
        }
    }

    /**
     * Device error mid-stream (camera in use / disconnect): the session
     * closes its capture session and device instead of leaking them in
     * ERROR, returns to CLOSED, and a later surface open streams again
     * without the owner having to call close() first.
     */
    @Test fun deviceErrorReleasesSessionAndReopenSucceeds() {
        val executor = Camera2Executor("Camera2SessionTest-dev-err")
        try {
            val driver = FakeDriver()
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)

            driver.deviceCallback!!.onError(4)
            executor.drain()
            assertEquals(SessionState.CLOSED, session.state)
            assertTrue(driver.device.sessionHandleRef.closed)
            assertTrue(driver.device.closed)

            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)
            assertEquals(2, driver.openCount)
        } finally {
            executor.shutdown()
        }
    }

    /** A synchronous openCamera throw leaves the session reopenable, not stuck in ERROR. */
    @Test fun syncOpenFailureReopenSucceeds() {
        val executor = Camera2Executor("Camera2SessionTest-open-throw")
        try {
            var throwOnOpen = true
            val delegate = FakeDriver()
            val driver = object : Camera2Driver {
                override fun openCamera(cameraId: String, callback: DeviceCallback) {
                    if (throwOnOpen) throw IllegalStateException("camera in use")
                    delegate.openCamera(cameraId, callback)
                }
                override fun createStillOutput(size: FrameSize): StillOutput? = null
            }
            val listener = RecordingListener()
            val session = newSession(driver, executor, listener)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.CLOSED, session.state)
            assertTrue(listener.errors.isNotEmpty())

            throwOnOpen = false
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)
        } finally {
            executor.shutdown()
        }
    }

    @Test fun parkedReopenIsCancelledByAnotherClose() {
        val executor = Camera2Executor("Camera2SessionTest-reopen-cancelled")
        try {
            val driver = FakeDriver()
            val session = newSession(driver, executor)
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            driver.device.onClosedHook = null
            session.close()
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            // Surface destroyed again before the old device closed.
            session.close()
            executor.drain()
            driver.deviceCallback!!.onClosed()
            executor.drain()
            assertEquals(1, driver.openCount)
            assertEquals(SessionState.CLOSED, session.state)
        } finally {
            executor.shutdown()
        }
    }

    @Test fun livenessWatchdogTriggersDegradeWhenFramesStallAfterConfigured() {
        val executor = Camera2Executor("Camera2SessionTest-watchdog-stall")
        try {
            val driver = FakeDriver()
            val kinds = mutableListOf<Camera2ErrorKind>()
            val messages = mutableListOf<String>()
            val session = Camera2Session(
                driver = driver,
                executor = executor,
                snapshot = snapshot(),
                listener = object : Camera2Session.Listener {
                    override fun onError(message: String, kind: Camera2ErrorKind) {
                        messages += message
                        kinds += kind
                    }
                },
            )
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)

            // Simulate SHIFTphone 8 freeze: only 1 frame arrives, then stream stalls.
            driver.device.sessionHandleRef.previewCallback!!.onPreviewResult(
                RawStillMetadata(sensorTimestampNs = 1_000L, frameNumber = 1L),
            )
            executor.drain()
            assertTrue(messages.isEmpty(), "must not trigger before deadline")

            Shadows.shadowOf(executor.looper).idleFor(
                Duration.ofMillis(Camera2Session.DEFAULT_FRAME_LIVENESS_TIMEOUT_MS + 100L),
            )
            executor.drain()
            assertEquals(listOf(Camera2ErrorKind.PIPELINE), kinds)
            assertTrue(messages.single().contains("stalled"), "got: $messages")
            assertEquals(SessionState.CLOSED, session.state)
            assertTrue(driver.device.sessionHandleRef.closed)
        } finally {
            executor.shutdown()
        }
    }

    @Test fun livenessWatchdogDoesNotTriggerWhenNormalFramesArrive() {
        val executor = Camera2Executor("Camera2SessionTest-watchdog-live")
        try {
            val driver = FakeDriver()
            val errors = mutableListOf<Pair<String, Camera2ErrorKind>>()
            val session = Camera2Session(
                driver = driver,
                executor = executor,
                snapshot = snapshot(),
                listener = object : Camera2Session.Listener {
                    override fun onError(message: String, kind: Camera2ErrorKind) {
                        errors += message to kind
                    }
                },
            )
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)

            val callback = driver.device.sessionHandleRef.previewCallback!!
            callback.onPreviewResult(RawStillMetadata(sensorTimestampNs = 1_000L, frameNumber = 1L))
            callback.onPreviewResult(RawStillMetadata(sensorTimestampNs = 2_000L, frameNumber = 2L))
            executor.drain()

            // Advance past the watchdog deadline to confirm it was cancelled after 2 frames.
            Shadows.shadowOf(executor.looper).idleFor(
                Duration.ofMillis(Camera2Session.DEFAULT_FRAME_LIVENESS_TIMEOUT_MS + 500L),
            )
            executor.drain()

            assertTrue(errors.isEmpty(), "healthy stream must not trigger watchdog: $errors")
            assertEquals(SessionState.STREAMING, session.state)
            session.close()
            executor.drain()
        } finally {
            executor.shutdown()
        }
    }

    @Test fun consecutiveStreamingFailureReportsPipelineErrorAndTearsDown() {
        val executor = Camera2Executor("Camera2SessionTest-stream-fail")
        try {
            val driver = FakeDriver()
            val kinds = mutableListOf<Camera2ErrorKind>()
            val session = Camera2Session(
                driver = driver,
                executor = executor,
                snapshot = snapshot(),
                listener = object : Camera2Session.Listener {
                    override fun onError(message: String, kind: Camera2ErrorKind) {
                        kinds += kind
                    }
                },
            )
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)

            driver.device.sessionHandleRef.previewCallback!!.onStreamingFailure(
                "repeating capture failed 3 times (reason 0)",
            )
            executor.drain()
            assertEquals(listOf(Camera2ErrorKind.PIPELINE), kinds)
            assertEquals(SessionState.CLOSED, session.state)
        } finally {
            executor.shutdown()
        }
    }

    @Test fun errorClassifierSeparatesTransientPolicyErrorsFromPipelineErrors() {
        assertEquals(
            Camera2ErrorKind.TRANSIENT,
            Camera2ErrorClassifier.classifyDeviceError(CameraDevice.StateCallback.ERROR_CAMERA_DISABLED),
        )
        assertEquals(
            Camera2ErrorKind.TRANSIENT,
            Camera2ErrorClassifier.classifyDeviceError(CameraDevice.StateCallback.ERROR_CAMERA_IN_USE),
        )
        assertEquals(
            Camera2ErrorKind.TRANSIENT,
            Camera2ErrorClassifier.classifyDeviceError(CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE),
        )
        assertEquals(
            Camera2ErrorKind.PIPELINE,
            Camera2ErrorClassifier.classifyDeviceError(CameraDevice.StateCallback.ERROR_CAMERA_DEVICE),
        )
        assertEquals(
            Camera2ErrorKind.PIPELINE,
            Camera2ErrorClassifier.classifyDeviceError(CameraDevice.StateCallback.ERROR_CAMERA_SERVICE),
        )

        assertEquals(
            Camera2ErrorKind.TRANSIENT,
            Camera2ErrorClassifier.classifyOpenFailure(SecurityException("camera policy disabled")),
        )
        assertEquals(
            Camera2ErrorKind.TRANSIENT,
            Camera2ErrorClassifier.classifyOpenFailure(
                CameraAccessException(CameraAccessException.CAMERA_DISABLED),
            ),
        )
        assertEquals(
            Camera2ErrorKind.TRANSIENT,
            Camera2ErrorClassifier.classifyOpenFailure(
                CameraAccessException(CameraAccessException.CAMERA_IN_USE),
            ),
        )
        assertEquals(
            Camera2ErrorKind.TRANSIENT,
            Camera2ErrorClassifier.classifyOpenFailure(
                CameraAccessException(CameraAccessException.MAX_CAMERAS_IN_USE),
            ),
        )
        assertEquals(
            Camera2ErrorKind.PIPELINE,
            Camera2ErrorClassifier.classifyOpenFailure(
                CameraAccessException(CameraAccessException.CAMERA_ERROR),
            ),
        )

        // End-to-end session callback classification: disabled + disconnect -> TRANSIENT, device -> PIPELINE.
        val executor = Camera2Executor("Camera2SessionTest-classify")
        try {
            val driver = FakeDriver()
            val kinds = mutableListOf<Camera2ErrorKind>()
            val session = Camera2Session(
                driver = driver,
                executor = executor,
                snapshot = snapshot(),
                listener = object : Camera2Session.Listener {
                    override fun onError(message: String, kind: Camera2ErrorKind) {
                        kinds += kind
                    }
                },
            )
            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            driver.deviceCallback!!.onError(CameraDevice.StateCallback.ERROR_CAMERA_DISABLED)
            executor.drain()

            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            driver.deviceCallback!!.onDisconnected()
            executor.drain()

            session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            driver.deviceCallback!!.onError(CameraDevice.StateCallback.ERROR_CAMERA_DEVICE)
            executor.drain()

            assertEquals(
                listOf(Camera2ErrorKind.TRANSIENT, Camera2ErrorKind.TRANSIENT, Camera2ErrorKind.PIPELINE),
                kinds,
            )
        } finally {
            executor.shutdown()
        }
    }
}
