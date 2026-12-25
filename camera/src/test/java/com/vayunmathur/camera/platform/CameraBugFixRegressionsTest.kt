package com.vayunmathur.camera.platform

import android.graphics.ImageFormat
import android.hardware.camera2.CameraMetadata
import android.util.Size
import android.view.Surface
import com.vayunmathur.camera.domain.StillDimensionParser
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.platform.camera2.Camera2Driver
import com.vayunmathur.camera.platform.camera2.Camera2Executor
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.CaptureSessionCallback
import com.vayunmathur.camera.platform.camera2.CaptureSessionHandle
import com.vayunmathur.camera.platform.camera2.CapturedStill
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.DeviceCallback
import com.vayunmathur.camera.platform.camera2.DeviceHandle
import com.vayunmathur.camera.platform.camera2.FrameSize
import com.vayunmathur.camera.platform.camera2.RawHeldFrame
import com.vayunmathur.camera.platform.camera2.RawNightMerger
import com.vayunmathur.camera.platform.camera2.RawRingConfig
import com.vayunmathur.camera.platform.camera2.RawRingFrameListener
import com.vayunmathur.camera.platform.camera2.RawRingOutput
import com.vayunmathur.camera.platform.camera2.RawStillMetadata
import com.vayunmathur.camera.platform.camera2.ReprocessInputConfig
import com.vayunmathur.camera.platform.camera2.ReprocessRingConfig
import com.vayunmathur.camera.platform.camera2.ResolvedRequestParams
import com.vayunmathur.camera.platform.camera2.ResolvedStillParams
import com.vayunmathur.camera.platform.camera2.RingFormat
import com.vayunmathur.camera.platform.camera2.RingFrameListener
import com.vayunmathur.camera.platform.camera2.RingFrameMeta
import com.vayunmathur.camera.platform.camera2.RingHeldFrame
import com.vayunmathur.camera.platform.camera2.RingOutput
import com.vayunmathur.camera.platform.camera2.StillOutput
import com.vayunmathur.camera.platform.camera2.StillResultCallback
import com.vayunmathur.camera.platform.camera2.YuvRingOutput
import com.vayunmathur.camera.platform.camera2.captureFromRing
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner

/** Focused regressions for Camera2 ring deadlock, reprocess failure, gain-map orientation, RAW stride, and ipma. */
@RunWith(RobolectricTestRunner::class)
class CameraBugFixRegressionsTest {

    @Test
    fun transformGainMapMatchesRotateThenFlipForEveryQuadrant() {
        // 2x3 sensor gain map:
        // [ 1, 2 ]
        // [ 3, 4 ]
        // [ 5, 6 ]
        val src = GainMapFrame(byteArrayOf(1, 2, 3, 4, 5, 6), width = 2, height = 3)

        // 90° CW -> 3x2:
        // [ 5, 3, 1 ]
        // [ 6, 4, 2 ]
        val r90 = StillEncoder.transformGainMap(src, 90, mirrored = false)
        assertEquals(3, r90.width)
        assertEquals(2, r90.height)
        assertContentEquals(byteArrayOf(5, 3, 1, 6, 4, 2), r90.gray)

        // 90° CW then horizontal flip -> 3x2:
        // [ 1, 3, 5 ]
        // [ 2, 4, 6 ]
        val r90m = StillEncoder.transformGainMap(src, 90, mirrored = true)
        assertEquals(3, r90m.width)
        assertEquals(2, r90m.height)
        assertContentEquals(byteArrayOf(1, 3, 5, 2, 4, 6), r90m.gray)

        // 270° CW -> 3x2:
        // [ 2, 4, 6 ]
        // [ 1, 3, 5 ]
        val r270 = StillEncoder.transformGainMap(src, 270, mirrored = false)
        assertEquals(3, r270.width)
        assertEquals(2, r270.height)
        assertContentEquals(byteArrayOf(2, 4, 6, 1, 3, 5), r270.gray)

        // 180° -> 2x3:
        // [ 6, 5 ]
        // [ 4, 3 ]
        // [ 2, 1 ]
        val r180 = StillEncoder.transformGainMap(src, 180, mirrored = false)
        assertEquals(2, r180.width)
        assertEquals(3, r180.height)
        assertContentEquals(byteArrayOf(6, 5, 4, 3, 2, 1), r180.gray)
    }

    @Test
    fun transformGainMapPreservesCustomMetadataParams() {
        val custom = com.vayunmathur.camera.domain.GainMapParams(
            min = -0.5f, max = 3.0f, gamma = 1.2f,
            offsetSdr = 0.01f, offsetHdr = 0.02f,
            hdrCapacityMin = 0.5f, hdrCapacityMax = 3.0f,
        )
        val src = GainMapFrame(byteArrayOf(1, 2, 3, 4), width = 2, height = 2, params = custom)
        val rotated = StillEncoder.transformGainMap(src, 90, mirrored = true)
        assertEquals(custom, rotated.params)
    }

    @Test
    fun rawNightMergerAcceptsPaddedStrideWithoutTrailingLastRowPadding() {
        // Android Image.Plane may omit trailing padding after the last row:
        // width=2 (tightRow=4), stride=8, height=2 -> buffer size = (2-1)*8 + 4 = 12 (< 2*8 = 16).
        val planeBytes = byteArrayOf(
            1, 2, 3, 4, 99, 99, 99, 99,
            5, 6, 7, 8,
        )
        val frame = object : RawHeldFrame {
            override val meta = RingFrameMeta(sensorTimestampNs = 100L, width = 2, height = 2, format = RingFormat.RAW_SENSOR)
            override val format = RingFormat.RAW_SENSOR
            override val rowStrideBytes = 8
            override fun copyRawBytes() = planeBytes
            override fun close() {}
        }
        val tight = RawNightMerger.tightRows(frame)
        assertNotNull(tight)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), tight)
    }

    @Test
    fun avifDimensionsHonoursIpmaFlagsBit0SeparatelyFromVersion() {
        fun box(type: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            val size = payload.size + 8
            out.write(byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()))
            out.write(type.toByteArray(Charsets.ISO_8859_1))
            out.write(payload)
            return out.toByteArray()
        }

        fun ispe(w: Int, h: Int): ByteArray = box(
            "ispe",
            byteArrayOf(
                0, 0, 0, 0,
                (w shr 24).toByte(), (w shr 16).toByte(), (w shr 8).toByte(), w.toByte(),
                (h shr 24).toByte(), (h shr 16).toByte(), (h shr 8).toByte(), h.toByte(),
            ),
        )

        // ISO 23008-12 ipma version=0, flags=1: 16-bit item_ID + 15-bit property_index.
        val ftyp = box("ftyp", "avif\u0000\u0000\u0000\u0000avif".toByteArray(Charsets.ISO_8859_1))
        val pitm = box("pitm", byteArrayOf(0, 0, 0, 0, 0, 1))
        val ipco = box("ipco", ispe(16, 12) + ispe(128, 96))
        val ipmaV0F1 = box(
            "ipma",
            byteArrayOf(
                0, 0, 0, 1, // version=0, flags=1 (15-bit property index)
                0, 0, 0, 1, // entry_count = 1 (u32)
                0, 1, // item_ID = 1 (u16 because version == 0)
                1, // association_count = 1
                0, 2, // essential=0, property_index=2 (u16 because flags & 1 != 0)
            ),
        )
        val meta = box("meta", byteArrayOf(0, 0, 0, 0) + pitm + box("iprp", ipco + ipmaV0F1))
        assertEquals(StillDimensions(128, 96), StillDimensionParser.avif(ftyp + meta))

        // ISO 23008-12 ipma version=1, flags=0: 32-bit item_ID + 7-bit property_index.
        val pitmV1 = box("pitm", byteArrayOf(1, 0, 0, 0, 0, 0, 0, 1))
        val ipmaV1F0 = box(
            "ipma",
            byteArrayOf(
                1, 0, 0, 0, // version=1, flags=0 (7-bit property index)
                0, 0, 0, 1, // entry_count = 1 (u32)
                0, 0, 0, 1, // item_ID = 1 (u32 because version == 1)
                1, // association_count = 1
                2, // essential=0, property_index=2 (u8 because flags & 1 == 0)
            ),
        )
        val metaV1 = box("meta", byteArrayOf(0, 0, 0, 0) + pitmV1 + box("iprp", ipco + ipmaV1F0))
        assertEquals(StillDimensions(128, 96), StillDimensionParser.avif(ftyp + metaV1))
    }

    @Test
    fun ringOutputsAllocateHeadroomAboveRingCapacityToPreventDeadlock() {
        val requestedYuvMax = mutableListOf<Int>()
        val requestedRawMax = mutableListOf<Int>()
        val mockSurface = Mockito.mock(Surface::class.java)

        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3,
            availableCapabilities = setOf(
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW,
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING,
            ),
            sizesByFormat = mapOf(
                ImageFormat.PRIVATE to listOf(Size(1920, 1080)),
                ImageFormat.JPEG to listOf(Size(4000, 3000)),
                ImageFormat.YUV_420_888 to listOf(Size(1920, 1080)),
                ImageFormat.RAW_SENSOR to listOf(Size(4000, 3000)),
            ),
        ).snapshot

        val driver = object : Camera2Driver {
            override fun openCamera(cameraId: String, callback: DeviceCallback) {
                callback.onOpened(object : DeviceHandle {
                    override val cameraId = "0"
                    override fun createCaptureSession(surfaces: List<Surface>, callback: CaptureSessionCallback) {
                        callback.onConfigured(noopSessionHandle())
                    }

                    override fun createReprocessableCaptureSession(
                        input: ReprocessInputConfig,
                        surfaces: List<Surface>,
                        callback: CaptureSessionCallback,
                    ) {
                        callback.onConfigured(noopSessionHandle())
                    }

                    override fun close() {}
                })
            }

            override fun createStillOutput(size: FrameSize): StillOutput = object : StillOutput {
                override val surface = mockSurface
                override fun setListener(listener: com.vayunmathur.camera.platform.camera2.JpegImageListener?) {}
                override fun close() {}
            }

            override fun createRingOutput(size: FrameSize): RingOutput? = null
            override fun createRingOutput(size: FrameSize, maxImages: Int): RingOutput {
                requestedYuvMax += maxImages
                return object : RingOutput {
                    override val surface = mockSurface
                    override fun setListener(listener: RingFrameListener?) {}
                    override fun close() {}
                }
            }

            override fun createRawRingOutput(size: FrameSize, format: RingFormat): RawRingOutput? = null
            override fun createRawRingOutput(size: FrameSize, format: RingFormat, maxImages: Int): RawRingOutput {
                requestedRawMax += maxImages
                return object : RawRingOutput {
                    override val surface = mockSurface
                    override fun setListener(listener: RawRingFrameListener?) {}
                    override fun close() {}
                }
            }
        }

        val executor = Camera2Executor("ring-headroom-test")
        val streamed = CountDownLatch(1)
        val session = Camera2Session(
            driver = driver,
            executor = executor,
            snapshot = snapshot,
            ringConfig = ReprocessRingConfig(enabled = true, capacity = 8),
            rawRingConfig = RawRingConfig(enabled = true, capacity = 6),
            listener = object : Camera2Session.Listener {
                override fun onStreaming(previewSize: FrameSize) {
                    streamed.countDown()
                }
            },
        )
        try {
            session.open("0", mockSurface, FrameSize(1920, 1080))
            assertTrue(streamed.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(8 + YuvRingOutput.ACQUIRE_HEADROOM), requestedYuvMax)
            assertEquals(listOf(6 + YuvRingOutput.ACQUIRE_HEADROOM), requestedRawMax)
        } finally {
            session.close()
            executor.shutdown()
        }
    }

    @Test
    fun throwingReprocessClearsPendingStillAndClosesHeldFrame() {
        val mockSurface = Mockito.mock(Surface::class.java)
        var ringListener: RingFrameListener? = null
        var jpegListener: com.vayunmathur.camera.platform.camera2.JpegImageListener? = null
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3,
            availableCapabilities = setOf(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING),
            sizesByFormat = mapOf(
                ImageFormat.PRIVATE to listOf(Size(1920, 1080)),
                ImageFormat.JPEG to listOf(Size(1920, 1080)),
                ImageFormat.YUV_420_888 to listOf(Size(1920, 1080)),
            ),
        ).snapshot

        val throwingSessionHandle = object : CaptureSessionHandle {
            override val isReprocessable = true
            override fun setRepeatingPreview(params: ResolvedRequestParams, target: Surface) {}
            override fun captureReprocess(
                params: ResolvedStillParams,
                stillTarget: Surface,
                frame: RingHeldFrame,
                callback: StillResultCallback,
            ): Boolean {
                throw IllegalStateException("simulated ImageWriter failure")
            }

            override fun captureStill(
                params: ResolvedStillParams,
                stillTarget: Surface,
                callback: StillResultCallback,
            ) {
                callback.onCompleted(RawStillMetadata(sensorTimestampNs = 200L))
                jpegListener?.onJpeg(byteArrayOf(1, 2, 3), 1920, 1080, 200L)
            }

            override fun close() {}
        }

        val driver = object : Camera2Driver {
            override fun openCamera(cameraId: String, callback: DeviceCallback) {
                callback.onOpened(object : DeviceHandle {
                    override val cameraId = "0"
                    override fun createCaptureSession(surfaces: List<Surface>, callback: CaptureSessionCallback) {
                        callback.onConfigured(throwingSessionHandle)
                    }

                    override fun createReprocessableCaptureSession(
                        input: ReprocessInputConfig,
                        surfaces: List<Surface>,
                        callback: CaptureSessionCallback,
                    ) {
                        callback.onConfigured(throwingSessionHandle)
                    }

                    override fun close() {}
                })
            }

            override fun createStillOutput(size: FrameSize): StillOutput = object : StillOutput {
                override val surface = mockSurface
                override fun setListener(listener: com.vayunmathur.camera.platform.camera2.JpegImageListener?) {
                    jpegListener = listener
                }

                override fun close() {}
            }

            override fun createRingOutput(size: FrameSize): RingOutput = object : RingOutput {
                override val surface = mockSurface
                override fun setListener(listener: RingFrameListener?) {
                    ringListener = listener
                }

                override fun close() {}
            }
        }

        val executor = Camera2Executor("reprocess-throw-test")
        val streamed = CountDownLatch(1)
        val session = Camera2Session(
            driver = driver,
            executor = executor,
            snapshot = snapshot,
            ringConfig = ReprocessRingConfig(enabled = true, capacity = 4),
            listener = object : Camera2Session.Listener {
                override fun onStreaming(previewSize: FrameSize) {
                    streamed.countDown()
                }
            },
        )
        try {
            session.open("0", mockSurface, FrameSize(1920, 1080))
            assertTrue(streamed.await(5, TimeUnit.SECONDS))

            var heldClosed = false
            ringListener?.onRingFrame(object : RingHeldFrame {
                override val meta = RingFrameMeta(sensorTimestampNs = 100L, width = 64, height = 48)
                override fun encodeJpeg(quality: Int): ByteArray = byteArrayOf(9, 8, 7)
                override fun close() {
                    heldClosed = true
                }
            })

            val firstDone = CountDownLatch(1)
            var firstBytes: ByteArray? = null
            session.captureFromRing(
                callback = object : Camera2Session.StillCallback {
                    override fun onStillCaptured(still: CapturedStill) {
                        firstBytes = still.jpegBytes
                        firstDone.countDown()
                    }

                    override fun onStillFailed(message: String) {
                        firstDone.countDown()
                    }
                },
                shutterTimestampNs = 150L,
            )
            assertTrue(firstDone.await(5, TimeUnit.SECONDS))
            // Reprocess throw closes the held frame and routes through hardware
            // TEMPLATE_STILL_CAPTURE JPEG (never software YuvImage fallback).
            assertContentEquals(byteArrayOf(1, 2, 3), firstBytes)
            assertTrue(heldClosed, "held frame must be closed after reprocess fallback")

            // A follow-up still capture must succeed (pendingStill must not be wedged).
            val secondDone = CountDownLatch(1)
            var secondBytes: ByteArray? = null
            session.capture(object : Camera2Session.StillCallback {
                override fun onStillCaptured(still: CapturedStill) {
                    secondBytes = still.jpegBytes
                    secondDone.countDown()
                }

                override fun onStillFailed(message: String) {
                    secondDone.countDown()
                }
            })
            assertTrue(secondDone.await(5, TimeUnit.SECONDS))
            assertContentEquals(byteArrayOf(1, 2, 3), secondBytes)
        } finally {
            session.close()
            executor.shutdown()
        }
    }

    private fun noopSessionHandle(): CaptureSessionHandle = object : CaptureSessionHandle {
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
}
