package com.vayunmathur.camera.platform.camera2

import android.graphics.ImageFormat
import android.util.Size
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StreamSelectionTest {

    private val supported = listOf(
        FrameSize(1920, 1080),
        FrameSize(1440, 1080),
        FrameSize(1280, 720),
        FrameSize(640, 480),
    )

    @Test fun exactMatchWins() {
        assertEquals(FrameSize(1280, 720),
            StreamSelection.selectPreviewSize(FrameSize(1280, 720), supported))
        assertTrue(StreamSelection.isSupported(FrameSize(1280, 720), supported))
        assertFalse(StreamSelection.isSupported(FrameSize(1280, 721), supported))
    }

    @Test fun sameAspectPicksSmallestCoveringThenLargest() {
        // 1600x900 is 16:9 like 1920x1080 and 1280x720: smallest covering is 1920x1080.
        assertEquals(FrameSize(1920, 1080),
            StreamSelection.selectPreviewSize(FrameSize(1600, 900), supported))
        // 2560x1440 (16:9) is covered by nothing: largest 16:9 wins.
        assertEquals(FrameSize(1920, 1080),
            StreamSelection.selectPreviewSize(FrameSize(2560, 1440), supported))
        // 960x720 is 4:3 like 1440x1080 and 640x480: smallest covering is 1440x1080.
        assertEquals(FrameSize(1440, 1080),
            StreamSelection.selectPreviewSize(FrameSize(960, 720), supported))
    }

    @Test fun noSameAspectFallsBackToClosestShapeDeterministically() {
        // Square request: 1440x1080 and 640x480 are both 4:3 (aspect 1.333,
        // distance 0.333); 1280x720 is 16:9 (distance 0.778) — a 4:3 size wins,
        // and between the two the closer area (1440x1080) wins.
        assertEquals(FrameSize(1440, 1080),
            StreamSelection.selectPreviewSize(FrameSize(1000, 1000), supported))
        // Selection is order-independent.
        assertEquals(
            StreamSelection.selectPreviewSize(FrameSize(1000, 1000), supported),
            StreamSelection.selectPreviewSize(FrameSize(1000, 1000), supported.reversed()),
        )
    }

    @Test fun emptySupportedSelectsNothing() {
        assertNull(StreamSelection.selectPreviewSize(FrameSize(1280, 720), emptyList()))
        assertEquals(PreviewSizeRejection.NoSupportedSizes,
            StreamSelection.rejectionFor(FrameSize(1280, 720), emptyList()))
        assertTrue(StreamSelection.validatePreviewSize(FrameSize(1280, 720), emptyList()).isFailure)
    }

    @Test fun validateReturnsSelectedSize() {
        val result = StreamSelection.validatePreviewSize(FrameSize(1600, 900), supported)
        assertTrue(result.isSuccess)
        assertEquals(FrameSize(1920, 1080), result.getOrThrow())
        assertNull(StreamSelection.rejectionFor(FrameSize(1600, 900), supported))
    }

    @Test fun analysisSizeCapsAtPhotoAnalysisPixels() {
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(
                ImageFormat.YUV_420_888 to listOf(
                    Size(1920, 1080), Size(1280, 960), Size(1280, 720), Size(640, 480),
                ),
            ),
        ).snapshot
        // Largest at/under ~1.2 MP wins (1280x960), never sensor resolution.
        assertEquals(FrameSize(1280, 960), StreamSelection.selectAnalysisSize(snapshot))
    }

    @Test fun analysisSizeOverCapPicksSmallestAndEmptyPicksNull() {
        val overCap = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(
                ImageFormat.YUV_420_888 to listOf(Size(4000, 3000), Size(1920, 1080)),
            ),
        ).snapshot
        assertEquals(FrameSize(1920, 1080), StreamSelection.selectAnalysisSize(overCap))
        val noYuv = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(640, 480))),
        ).snapshot
        assertNull(StreamSelection.selectAnalysisSize(noYuv))
    }

    @Test fun limitedPlanIsGuaranteedComboOnly() {
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
            sizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(Size(4080, 3072)),
                ImageFormat.JPEG_R to listOf(Size(4080, 3072)),
                ImageFormat.RAW_SENSOR to listOf(Size(4080, 2288)),
                ImageFormat.YUV_420_888 to listOf(
                    Size(4080, 3072), Size(1920, 1080), Size(1280, 960),
                ),
            ),
            availableCapabilities = setOf(
                android.hardware.camera2.CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW,
            ),
        ).snapshot
        val plan = StreamSelection.planSessionStreams(
            snapshot, ringEnabled = true, rawEnabled = true,
            ultraHdrEnabled = true, hasAnalysisConsumer = true,
        )
        // Richest legal LIMITED combo: JPEG MAX + one YUV <=1080p, no
        // JPEG_R / RAW / second YUV, preview capped at 1080p.
        assertEquals(FrameSize(4080, 3072), plan.jpeg)
        assertNull(plan.jpegR)
        assertNull(plan.raw)
        assertNull(plan.ring)
        assertEquals(FrameSize(1280, 960), plan.analysis)
        assertEquals(StreamSelection.LIMITED_STREAM_MAX_PIXELS, plan.previewMaxPixels)
        // Without an analysis consumer, a lens without YUV_REPROCESSING still
        // does not allocate a YUV ring (stills stay on hardware JPEG).
        val noReprocessRingPlan = StreamSelection.planSessionStreams(
            snapshot, ringEnabled = true, rawEnabled = true,
            ultraHdrEnabled = true, hasAnalysisConsumer = false,
        )
        assertNull(noReprocessRingPlan.ring)
        assertNull(noReprocessRingPlan.analysis)

        // With YUV_REPROCESSING and no analysis consumer, the single YUV serves
        // the hardware-reprocessable ring.
        val reprocessableSnapshot = snapshot.copy(
            availableCapabilities = snapshot.availableCapabilities +
                android.hardware.camera2.CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING,
            reprocessInputSizesByFormat = mapOf(ImageFormat.YUV_420_888 to listOf(Size(1920, 1080))),
        )
        val ringPlan = StreamSelection.planSessionStreams(
            reprocessableSnapshot, ringEnabled = true, rawEnabled = true,
            ultraHdrEnabled = true, hasAnalysisConsumer = false,
        )
        assertEquals(FrameSize(1920, 1080), ringPlan.ring)
        assertNull(ringPlan.analysis)
    }

    @Test fun fullPlanKeepsRichOutputs() {
        // FULL (1) is below LEVEL_3: no guaranteed RAW/JPEG_R combo, so the
        // conservative guaranteed plan applies there too.
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_FULL,
            sizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(Size(4080, 3072)),
                ImageFormat.JPEG_R to listOf(Size(4080, 3072)),
                ImageFormat.YUV_420_888 to listOf(Size(1920, 1080), Size(1280, 960)),
            ),
        ).snapshot
        val plan = StreamSelection.planSessionStreams(
            snapshot, ringEnabled = false, rawEnabled = false,
            ultraHdrEnabled = true, hasAnalysisConsumer = true,
        )
        assertNull(plan.jpegR)
        assertEquals(FrameSize(1280, 960), plan.analysis)
        assertEquals(StreamSelection.LIMITED_STREAM_MAX_PIXELS, plan.previewMaxPixels)
    }

    @Test fun level3PlanKeepsRichOutputs() {
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_3,
            sizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(Size(4080, 3072)),
                ImageFormat.JPEG_R to listOf(Size(4080, 3072)),
                ImageFormat.YUV_420_888 to listOf(Size(1920, 1080), Size(1280, 960)),
            ),
        ).snapshot
        val plan = StreamSelection.planSessionStreams(
            snapshot, ringEnabled = false, rawEnabled = false,
            ultraHdrEnabled = true, hasAnalysisConsumer = true,
        )
        assertEquals(FrameSize(4080, 3072), plan.jpegR)
        assertEquals(FrameSize(1280, 960), plan.analysis)
        assertNull(plan.previewMaxPixels)
    }

    @Test fun sessionPreviewSizeAppliesLimitedCapAndMatchesSessionSelection() {
        // LIMITED lens with a 4K-class SurfaceTexture size: the session
        // selection (and the surface buffer pin, which uses this same
        // helper) must stay at/under the 1080p guaranteed cap.
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
            sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(640, 480))),
            surfaceTextureSizes = listOf(
                Size(4000, 3000), Size(1920, 1080), Size(1440, 1080), Size(1280, 720),
            ),
        ).snapshot
        // Portrait view request (TextureView in a 3:4 box): no portrait
        // sizes exist, so closest aspect under the cap wins — never 4K.
        val selected = StreamSelection.selectSessionPreviewSize(
            FrameSize(1080, 1440), snapshot,
        )
        assertEquals(FrameSize(1440, 1080), selected)
        assertTrue(selected!!.area.toLong() <= StreamSelection.LIMITED_STREAM_MAX_PIXELS)
    }

    @Test fun portraitViewSelectsNativeSensorAspectNotSquare() {
        // Pixel 9 Pro regression: the HAL lists a square 1080x1080 size.
        // The view request is display-oriented (1344x1792, 3:4 portrait)
        // while supported sizes are sensor-oriented; comparing raw aspects
        // made the square (1.0) beat 4:3 (1.333) for a 0.75 request, and
        // the preview showed a twice-cropped ~56% of the still's frame.
        val sizes = listOf(
            Size(1920, 1080), Size(1440, 1080), Size(1080, 1080), Size(1280, 720),
        )
        val back = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            lensFacingRaw = android.hardware.camera2.CameraMetadata.LENS_FACING_BACK,
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
            sensorOrientationDegrees = 90,
            surfaceTextureSizes = sizes,
        ).snapshot
        assertEquals(
            FrameSize(1440, 1080),
            StreamSelection.selectSessionPreviewSize(FrameSize(1344, 1792), back),
        )
        // Front lens (sensor 270 on this device) swaps the same way.
        val front = CharacteristicsFacade.fromFakeMap(
            cameraId = "1",
            lensFacingRaw = android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT,
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
            sensorOrientationDegrees = 270,
            surfaceTextureSizes = sizes,
        ).snapshot
        assertEquals(
            FrameSize(1440, 1080),
            StreamSelection.selectSessionPreviewSize(FrameSize(1344, 1792), front),
        )
        // Landscape display (relative rotation 0): the unswapped request
        // is already sensor-oriented and still picks 4:3.
        assertEquals(
            FrameSize(1440, 1080),
            StreamSelection.selectSessionPreviewSize(
                FrameSize(1792, 1344), back, displayRotationDegrees = 90,
            ),
        )
    }

    @Test fun supportedSizesPreferSurfaceTextureThenPrivate() {
        val withTexture = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(640, 480))),
            surfaceTextureSizes = listOf(Size(1920, 1080), Size(1280, 720)),
        )
        assertEquals(
            listOf(FrameSize(1920, 1080), FrameSize(1280, 720)),
            StreamSelection.supportedPreviewSizes(withTexture.snapshot),
        )
        val privateOnly = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(640, 480))),
        )
        assertEquals(
            listOf(FrameSize(640, 480)),
            StreamSelection.supportedPreviewSizes(privateOnly.snapshot),
        )
    }

    @Test fun selectJpegSizeIncludesHighResolutionSizesAndPrefersNativeAspect() {
        // Galaxy A15 / MediaTek (#988): standard getOutputSizes(JPEG) is capped at 1080p-height
        // burst sizes (where 2336x1080 has the largest area), while 12 MP lives in
        // getHighResolutionOutputSizes(JPEG).
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
            activeArrayWidth = 4080,
            activeArrayHeight = 3060,
            sizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(
                    Size(2336, 1080), Size(1920, 1080), Size(1440, 1080), Size(1080, 1080),
                ),
                ImageFormat.YUV_420_888 to listOf(
                    Size(1920, 1080), Size(1280, 960), Size(1080, 1080),
                ),
            ),
            highResolutionSizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(
                    Size(4080, 3060), Size(4080, 2296), Size(4080, 1884), Size(3056, 3056),
                ),
                ImageFormat.YUV_420_888 to listOf(Size(4080, 3060)),
            ),
        ).snapshot

        // Still picks 12 MP 4:3 from high-res sizes.
        assertEquals(FrameSize(4080, 3060), StreamSelection.selectJpegSize(snapshot))
        // Degraded fallback (no high-res) picks native 4:3 1440x1080, never 2336x1080.
        assertEquals(
            FrameSize(1440, 1080),
            StreamSelection.selectJpegSize(snapshot, includeHighResolution = false),
        )
        // High-res YUV must never leak into fast analysis/ring streams.
        assertFalse(FrameSize(4080, 3060) in StreamSelection.supportedYuvSizes(snapshot))
        assertEquals(FrameSize(1280, 960), StreamSelection.selectAnalysisSize(snapshot))

        val highResPlan = StreamSelection.planSessionStreams(
            snapshot, ringEnabled = false, rawEnabled = false,
            ultraHdrEnabled = false, hasAnalysisConsumer = true,
            allowHighResolutionStill = true,
        )
        assertEquals(FrameSize(4080, 3060), highResPlan.jpeg)
        val fallbackPlan = StreamSelection.planSessionStreams(
            snapshot, ringEnabled = false, rawEnabled = false,
            ultraHdrEnabled = false, hasAnalysisConsumer = true,
            allowHighResolutionStill = false,
        )
        assertEquals(FrameSize(1440, 1080), fallbackPlan.jpeg)
    }

    @Test fun selectJpegSizeOnHeightCappedListPrefersNativeFourThreeOverWiderScreenRatio() {
        // Even with 16px macroblock rounding on a wider size (2400x1088), native 4:3 (1440x1080)
        // wins over full-screen ratios when high-res sizes are absent.
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(
                    Size(2400, 1088), Size(2336, 1080), Size(1920, 1080), Size(1440, 1080), Size(1080, 1080),
                ),
            ),
        ).snapshot
        assertEquals(FrameSize(1440, 1080), StreamSelection.selectJpegSize(snapshot))
    }

    @Test fun selectBestStillSizeHandlesActiveArrayAspectAndTinyNativeFallback() {
        val wideSensor = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            activeArrayWidth = 3840,
            activeArrayHeight = 2160,
            sizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(Size(3840, 2160), Size(1440, 1080)),
            ),
        ).snapshot
        assertEquals(FrameSize(3840, 2160), StreamSelection.selectJpegSize(wideSensor))

        // If the only 4:3 entry is tiny VGA while 16:9 offers >2x usable pixels after cropping,
        // pick the larger size rather than downgrading to VGA.
        val tinyNative = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(
                ImageFormat.JPEG to listOf(Size(640, 480), Size(3840, 2160)),
            ),
        ).snapshot
        assertEquals(FrameSize(3840, 2160), StreamSelection.selectJpegSize(tinyNative))

        // JPEG_R also reads high-res sizes and prefers native aspect.
        val jpegR = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            sizesByFormat = mapOf(ImageFormat.JPEG_R to listOf(Size(2336, 1080), Size(1440, 1080))),
            highResolutionSizesByFormat = mapOf(ImageFormat.JPEG_R to listOf(Size(4080, 3060))),
        ).snapshot
        assertEquals(FrameSize(4080, 3060), StreamSelection.selectJpegRSize(jpegR))
        assertEquals(
            FrameSize(1440, 1080),
            StreamSelection.selectJpegRSize(jpegR, includeHighResolution = false),
        )
    }

    @Test fun level3PlanNeverExceedsFourOutputsAndOmitsRawOutsideNight() {
        val snapshot = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_3,
            sizesByFormat = mapOf(
                ImageFormat.PRIVATE to listOf(Size(1920, 1080), Size(1440, 1080)),
                ImageFormat.JPEG to listOf(Size(4096, 3072)),
                ImageFormat.JPEG_R to listOf(Size(4096, 3072)),
                ImageFormat.RAW_SENSOR to listOf(Size(4096, 3072)),
                ImageFormat.YUV_420_888 to listOf(
                    Size(4096, 3072), Size(1920, 1080), Size(1280, 960),
                ),
            ),
            availableCapabilities = setOf(
                android.hardware.camera2.CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW,
                android.hardware.camera2.CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING,
            ),
            reprocessInputSizesByFormat = mapOf(
                ImageFormat.YUV_420_888 to listOf(Size(4096, 3072), Size(1920, 1080)),
            ),
        ).snapshot

        for (ring in listOf(false, true)) {
            for (raw in listOf(false, true)) {
                for (ultraHdr in listOf(false, true)) {
                    for (analysis in listOf(false, true)) {
                        val plan = StreamSelection.planSessionStreams(
                            snapshot = snapshot,
                            ringEnabled = ring,
                            rawEnabled = raw,
                            ultraHdrEnabled = ultraHdr,
                            hasAnalysisConsumer = analysis,
                        )
                        assertTrue(
                            plan.totalOutputCount <= StreamSelection.MAX_LEVEL3_OUTPUTS,
                            "LEVEL_3 plan exceeded 4 outputs for ring=$ring raw=$raw ultraHdr=$ultraHdr " +
                                "analysis=$analysis: $plan (total=${plan.totalOutputCount})",
                        )
                        if (!raw) {
                            assertNull(plan.raw, "RAW ring must be omitted outside Night mode")
                        }
                    }
                }
            }
        }

        // Night mode with every optional output enabled stays at 4 outputs (preview + jpeg + analysis + raw).
        val nightPlan = StreamSelection.planSessionStreams(
            snapshot = snapshot,
            ringEnabled = true,
            rawEnabled = true,
            ultraHdrEnabled = true,
            hasAnalysisConsumer = true,
        )
        assertEquals(StreamSelection.MAX_LEVEL3_OUTPUTS, nightPlan.totalOutputCount)
        assertEquals(FrameSize(4096, 3072), nightPlan.jpeg)
        assertEquals(FrameSize(1280, 960), nightPlan.analysis)
        assertEquals(FrameSize(4096, 3072), nightPlan.raw)
        assertNull(nightPlan.jpegR)
        assertNull(nightPlan.ring)
    }

    @Test fun selectRingSizeRespectsMaxRingPixelsCap() {
        // SHIFTphone 8 / CamX pattern: reprocess input only advertises full-sensor 12.6 MP.
        // selectRingSize must return null rather than configuring a 12.6 MP YUV streaming ring.
        val oversizedOnly = CharacteristicsFacade.fromFakeMap(
            cameraId = "0",
            hardwareLevel = android.hardware.camera2.CameraMetadata
                .INFO_SUPPORTED_HARDWARE_LEVEL_3,
            sizesByFormat = mapOf(
                ImageFormat.YUV_420_888 to listOf(
                    Size(4096, 3072), Size(1920, 1080), Size(1280, 960),
                ),
            ),
            availableCapabilities = setOf(
                android.hardware.camera2.CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING,
            ),
            reprocessInputSizesByFormat = mapOf(
                ImageFormat.YUV_420_888 to listOf(Size(4096, 3072)),
            ),
        ).snapshot
        assertNull(StreamSelection.selectRingSize(oversizedOnly))

        // When a <= 4 MP reprocessable size is advertised, select it cleanly.
        val withCappedReprocess = oversizedOnly.copy(
            reprocessInputSizesByFormat = mapOf(
                ImageFormat.YUV_420_888 to listOf(Size(4096, 3072), Size(1920, 1080)),
            ),
        )
        assertEquals(FrameSize(1920, 1080), StreamSelection.selectRingSize(withCappedReprocess))
    }
}
