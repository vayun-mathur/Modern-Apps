package com.vayunmathur.camera.platform

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraMetadata
import android.net.Uri
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.camera.MainActivity
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.camera.domain.still.CameraAspectRatio
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.intents.CameraLaunchIntent
import com.vayunmathur.camera.intents.CameraLaunchRequest
import com.vayunmathur.camera.platform.camera2.Camera2DeviceCoordinator
import com.vayunmathur.camera.platform.camera2.Camera2Driver
import com.vayunmathur.camera.platform.camera2.Camera2Executor
import com.vayunmathur.camera.platform.camera2.Camera2ExtensionSession
import com.vayunmathur.camera.platform.camera2.CaptureSessionCallback
import com.vayunmathur.camera.platform.camera2.CaptureSessionHandle
import com.vayunmathur.camera.platform.camera2.CapturedStill
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.DeviceCallback
import com.vayunmathur.camera.platform.camera2.DeviceHandle
import com.vayunmathur.camera.platform.camera2.ExtensionModeSupport
import com.vayunmathur.camera.platform.camera2.FrameSize
import com.vayunmathur.camera.platform.camera2.JpegImageListener
import com.vayunmathur.camera.platform.camera2.RawStillMetadata
import com.vayunmathur.camera.platform.camera2.ResolvedRequestParams
import com.vayunmathur.camera.platform.camera2.ResolvedStillParams
import com.vayunmathur.camera.platform.camera2.SessionState
import com.vayunmathur.camera.platform.camera2.StillDeliveryCoordinator
import com.vayunmathur.camera.platform.camera2.StillEngine
import com.vayunmathur.camera.platform.camera2.StillEngineInput
import com.vayunmathur.camera.platform.camera2.StillEnginePolicy
import com.vayunmathur.camera.platform.camera2.StillOutput
import com.vayunmathur.camera.platform.camera2.StillOutputTag
import com.vayunmathur.camera.platform.camera2.StillResultCallback
import com.vayunmathur.camera.platform.still.StillPipeline
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * End-to-end unit tests for the redesigned capture system (#932, #992, #997):
 * - [Camera2DeviceCoordinator] serialized close->reopen & error recovery
 * - [StillDeliveryCoordinator] output-tag matching & teardown cancellation
 * - [StillPipeline.cropAndOrientUprightOnce] single-pass crop+orient & subsampled thumbnails
 * - [StillEnginePolicy] manual shutter override exclusion
 * - Night Extension shutter dispatch when `activeCamera2Session == null`
 * - `ACTION_VIDEO_CAPTURE` + `EXTRA_OUTPUT` + `EXTRA_DURATION_LIMIT` + warm `onNewIntent`
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class CameraCaptureRedesignTest {
    private fun Camera2Executor.drain() {
        val latch = CountDownLatch(1)
        execute { latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
    }

    @Test fun coordinatorParksReopenUntilPriorDeviceDeliversOnClosed() {
        val executor = Camera2Executor("CoordTest")
        try {
            var openCalls = 0
            var firstCallback: DeviceCallback? = null
            var outputsClosed = 0
            val driver =
                object : Camera2Driver {
                    override fun openCamera(
                        cameraId: String,
                        callback: DeviceCallback,
                    ) {
                        openCalls++
                        if (openCalls == 1) firstCallback = callback
                        callback.onOpened(
                            object : DeviceHandle {
                                override val cameraId: String = cameraId

                                override fun createCaptureSession(
                                    surfaces: List<Surface>,
                                    callback: CaptureSessionCallback,
                                ) = Unit

                                // Withhold onClosed to simulate async HAL teardown.
                                override fun close() = Unit
                            },
                        )
                    }

                    override fun createStillOutput(size: FrameSize): StillOutput? = null
                }
            val coordinator =
                Camera2DeviceCoordinator<String>(
                    driver = driver,
                    executor = executor,
                    onStateChanged = {},
                    onError = { _, _ -> },
                    onCloseOutputs = { outputsClosed++ },
                )
            coordinator.open("0") { id -> coordinator.openDevice(id) { _, _ -> } }
            executor.drain()
            assertEquals(1, openCalls)
            assertEquals(SessionState.OPEN, coordinator.state)

            // Close and immediately request a reopen before HAL signals onClosed.
            coordinator.close()
            coordinator.open("0") { id -> coordinator.openDevice(id) { _, _ -> } }
            executor.drain()
            assertEquals(1, openCalls, "reopen must park until real onClosed arrives")
            assertEquals(1, outputsClosed)

            // Deliver real onClosed: parked reopen executes now.
            executor.execute { firstCallback?.onClosed() }
            executor.drain()
            assertEquals(2, openCalls, "parked reopen must execute upon onClosed")
            assertEquals(SessionState.OPEN, coordinator.state)
        } finally {
            executor.shutdown()
        }
    }

    @Test fun stillDeliveryCoordinatorMatchesOutputTagAndCancelsOnTeardown() {
        val executor = Camera2Executor("DeliveryTest")
        try {
            val delivery = StillDeliveryCoordinator(executor)
            var captured: CapturedStill? = null
            var failure: String? = null
            val params =
                ResolvedStillParams(
                    zoomRatio = 1f,
                    cropRegion = null,
                    flashMode = CameraMetadata.FLASH_MODE_OFF,
                    aeMode = CameraMetadata.CONTROL_AE_MODE_ON,
                    aeExposureCompensationSteps = 0,
                    afRegions = emptyList(),
                    aeRegions = emptyList(),
                    meteringActive = false,
                    flashResolution = com.vayunmathur.camera.domain.FlashResolution.NONE,
                    requiresScreenFlash = false,
                    jpegOrientationDegrees = 90,
                    mirrored = false,
                )
            val pending =
                delivery.begin(
                    params = params,
                    tag = StillOutputTag.ULTRA_HDR_JPEG_R,
                    onCaptured = { captured = it },
                    onFailed = { failure = it },
                )
            // Mismatched tag bytes are ignored.
            delivery.onBytes(byteArrayOf(1, 2), 100, 100, StillOutputTag.JPEG)
            delivery.onResult(pending, RawStillMetadata(iso = 200))
            executor.drain()
            assertNull(captured)

            // Matching tag completes delivery.
            delivery.onBytes(byteArrayOf(3, 4, 5), 400, 300, StillOutputTag.ULTRA_HDR_JPEG_R)
            executor.drain()
            assertNotNull(captured)
            assertEquals(StillOutputTag.ULTRA_HDR_JPEG_R, captured?.tag)
            assertEquals(90, captured?.metadata?.rotationDegrees)
            assertEquals(200, captured?.metadata?.iso)
            assertFalse(delivery.isInFlight)

            // Teardown cancels any new pending still cleanly.
            delivery.begin(
                params = params,
                tag = StillOutputTag.JPEG,
                onCaptured = {},
                onFailed = { failure = it },
            )
            delivery.cancelForTeardown("closed")
            assertEquals("closed", failure)
            assertFalse(delivery.isInFlight)
        } finally {
            executor.shutdown()
        }
    }

    @Test fun singlePassCropAndOrientProducesExactUprightDimensionsAndRecyclesSource() {
        // Sensor 400x300 (4:3 landscape), rotated 90° CW -> upright 300x400 (3:4),
        // centre-cropped to 1:1 -> 300x300 in one pass!
        val src = createBitmap(400, 300)
        val result =
            StillPipeline.cropAndOrientUprightOnce(
                decoded = src,
                orientation = PixelOrientation.Sensor(rotationDegrees = 90, mirrored = true),
                aspect = CameraAspectRatio.RATIO_1_1,
            )
        assertTrue(src.isRecycled, "source bitmap must be recycled after transform")
        assertEquals(300, result.width)
        assertEquals(300, result.height)
        result.recycle()

        // Identity with no crop returns the exact same bitmap (zero-copy).
        val identity = createBitmap(300, 400)
        val same =
            StillPipeline.cropAndOrientUprightOnce(
                decoded = identity,
                orientation = PixelOrientation.Upright,
                aspect = CameraAspectRatio.RATIO_4_3,
            )
        assertSame(identity, same)
        assertFalse(identity.isRecycled)
        identity.recycle()
    }

    @Test fun decodeSubsampledBitmapCapsDecodedDimensions() {
        val large = createBitmap(1600, 1200)
        val bytes =
            ByteArrayOutputStream().use { out ->
                large.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
        large.recycle()

        val decoded = decodeSubsampledBitmap(bytes, targetMaxSide = 512)
        assertNotNull(decoded)
        assertTrue(
            maxOf(decoded.width, decoded.height) <= 800,
            "expected subsampled bitmap, got ${decoded.width}x${decoded.height}",
        )
        decoded.recycle()
    }

    @Test fun zeroAllocUltraHdrAndExifHeaderScanningMatchesExpected() {
        val exifPayload =
            byteArrayOf(
                'E'.code.toByte(),
                'x'.code.toByte(),
                'i'.code.toByte(),
                'f'.code.toByte(),
                0,
                0,
                0x4D,
                0x4D,
                0,
                42,
            )
        val xmpPayload = "http://ns.adobe.com/xap/1.0/\u0000<hdrgm:Version/>".toByteArray(Charsets.US_ASCII)
        val jpeg =
            ByteArrayOutputStream()
                .apply {
                    write(0xFF)
                    write(0xD8) // SOI
                    write(0xFF)
                    write(0xE1) // APP1 EXIF
                    val exifLen = exifPayload.size + 2
                    write((exifLen shr 8) and 0xFF)
                    write(exifLen and 0xFF)
                    write(exifPayload)
                    write(0xFF)
                    write(0xE1) // APP1 XMP Ultra HDR
                    val xmpLen = xmpPayload.size + 2
                    write((xmpLen shr 8) and 0xFF)
                    write(xmpLen and 0xFF)
                    write(xmpPayload)
                    write(0xFF)
                    write(0xDA)
                    write(0x00)
                    write(0x02) // SOS
                }.toByteArray()

        assertTrue(StillFormatRouting.isUltraHdrJpeg(jpeg))
        val tiff = StillFormatRouting.extractExifTiff(jpeg)
        assertNotNull(tiff)
        assertEquals(listOf<Byte>(0x4D, 0x4D, 0, 42), tiff.toList())
    }

    @Test fun manualExposureOverrideExcludesPlainDirectStill() {
        val plain = StillEngineInput(mode = CameraMode.PHOTO, hasJpegOutput = true)
        assertEquals(StillEngine.CAMERA2, StillEnginePolicy.select(plain))
        val manualLong = plain.copy(manualExposureOverride = true)
        assertEquals(StillEngine.CAMERA2_ROUTED, StillEnginePolicy.select(manualLong))
        assertFalse(StillEnginePolicy.usesCamera2(manualLong))
    }

    @Test fun capturePhotoDispatchesToNightExtensionSessionWhenStandardSessionIsNull() {
        val executor = Camera2Executor("NightShutterTest")
        try {
            val vm = CameraViewModel(ApplicationProvider.getApplicationContext())
            var stillCapturedCount = 0
            var jpegListener: JpegImageListener? = null
            val fakeStillOutput =
                object : StillOutput {
                    override val surface: Surface = mock(Surface::class.java)

                    override fun setListener(listener: JpegImageListener?) {
                        jpegListener = listener
                    }

                    override fun close() = Unit
                }
            val fakeSession =
                object : CaptureSessionHandle {
                    override fun setRepeatingPreview(
                        params: ResolvedRequestParams,
                        target: Surface,
                    ) = Unit

                    override fun captureStill(
                        params: ResolvedStillParams,
                        stillTarget: Surface,
                        callback: StillResultCallback,
                    ) {
                        stillCapturedCount++
                        callback.onCompleted(RawStillMetadata(iso = 400))
                        jpegListener?.onJpeg(
                            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
                            100,
                            100,
                            0L,
                        )
                    }

                    override fun close() = Unit
                }
            val fakeDevice =
                object : DeviceHandle {
                    override val cameraId: String = "0"

                    override fun createCaptureSession(
                        surfaces: List<Surface>,
                        callback: CaptureSessionCallback,
                    ) = Unit

                    override fun createExtensionCaptureSession(
                        extensionMode: Int,
                        surfaces: List<Surface>,
                        callback: CaptureSessionCallback,
                    ) {
                        callback.onConfigured(fakeSession)
                    }

                    override fun close() = Unit
                }
            val fakeDriver =
                object : Camera2Driver {
                    override fun openCamera(
                        cameraId: String,
                        callback: DeviceCallback,
                    ) {
                        callback.onOpened(fakeDevice)
                    }

                    override fun createStillOutput(size: FrameSize): StillOutput = fakeStillOutput
                }
            val snap =
                CharacteristicsFacade
                    .fromFakeMap(
                        cameraId = "0",
                        lensFacingRaw = CameraMetadata.LENS_FACING_BACK,
                        zoomRatioRange = Range(1f, 5f),
                        hasFlashUnit = true,
                        exposureCompensationEvRange = Range(-2f, 2f),
                        sizesByFormat =
                            mapOf(
                                ImageFormat.PRIVATE to listOf(Size(1280, 720)),
                                ImageFormat.JPEG to listOf(Size(4000, 3000)),
                            ),
                        activeArrayWidth = 4000,
                        activeArrayHeight = 3000,
                        sensorOrientationDegrees = 90,
                        exposureCompensationStepEv = 0.5f,
                        maxAfRegions = 1,
                        maxAeRegions = 1,
                        availableExtensionModes =
                            listOf(
                                android.hardware.camera2.CameraExtensionCharacteristics.EXTENSION_NIGHT,
                            ),
                        extensionSupport =
                            mapOf(
                                android.hardware.camera2.CameraExtensionCharacteristics.EXTENSION_NIGHT to
                                    ExtensionModeSupport(
                                        mode = android.hardware.camera2.CameraExtensionCharacteristics.EXTENSION_NIGHT,
                                        previewSizes = listOf(Size(1280, 720)),
                                        jpegSizes = listOf(Size(4000, 3000)),
                                    ),
                            ),
                    ).snapshot
            val extSession = Camera2ExtensionSession(fakeDriver, executor, snap)
            extSession.open("0", mock(Surface::class.java), FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, extSession.state)

            // Standard session is null (as happens when Camera2NightPreview owns the viewfinder).
            vm.activeCamera2Session = null
            vm.registerCamera2ExtensionSession(extSession)
            vm.capturePhoto()
            executor.drain()

            assertEquals(1, stillCapturedCount, "shutter must fire on the live Night extension session")
            extSession.close()
            executor.drain()
        } finally {
            executor.shutdown()
        }
    }

    @Test fun videoCaptureIntentParsesDurationLimitLocksModesAndReturnsReadPermission() {
        val outputUri = Uri.parse("content://com.caller.app.files/clip.mp4")
        val videoIntent =
            Intent(MediaStore.ACTION_VIDEO_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, outputUri)
                .putExtra(MediaStore.EXTRA_DURATION_LIMIT, 15)
        val parsed = CameraLaunchIntent.parse(videoIntent, "com.vayunmathur.camera")
        assertEquals(CameraLaunchRequest.VideoCapture(outputUri, durationLimitSec = 15), parsed)

        // Mode gating on ViewModel during VIDEO_CAPTURE intent.
        val vm = CameraViewModel(ApplicationProvider.getApplicationContext())
        vm.enableVideoCaptureForResult(outputUri, durationLimitSec = 15) {}
        assertEquals(CameraMode.VIDEO, vm.cameraMode.value)
        assertEquals(15, vm.videoDurationLimitSec)
        vm.switchCameraMode(CameraMode.PHOTO)
        assertEquals(CameraMode.VIDEO, vm.cameraMode.value, "photo mode must be locked out")
        vm.switchCameraMode(CameraMode.SLOW_MO)
        assertEquals(CameraMode.VIDEO, vm.cameraMode.value, "slo-mo must be locked out")
        vm.switchCameraMode(CameraMode.CINEMATIC)
        assertEquals(CameraMode.CINEMATIC, vm.cameraMode.value)

        // Warm onNewIntent and result hand-back with FLAG_GRANT_READ_URI_PERMISSION + ClipData.
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).create()
        val activity = controller.get()
        controller.newIntent(videoIntent)
        val finishMethod =
            MainActivity::class.java
                .getDeclaredMethod(
                    "finishWithVideoCaptureResult",
                    Uri::class.java,
                ).apply { isAccessible = true }
        finishMethod.invoke(activity, outputUri)

        val shadow = shadowOf(activity)
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_OK, shadow.resultCode)
        assertEquals(outputUri, shadow.resultIntent?.data)
        assertTrue(
            (shadow.resultIntent?.flags ?: 0) and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
            "result intent must grant read URI permission to caller",
        )
        assertEquals(
            outputUri,
            shadow.resultIntent
                ?.clipData
                ?.getItemAt(0)
                ?.uri,
        )
        controller.destroy()
    }
}
