package com.vayunmathur.camera.domain.still

import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.domain.StillFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StillModelsTest {
    @Test
    fun uprightOrientationRequiresNoTransformAndTagsNormal() {
        val upright = PixelOrientation.Upright
        assertFalse(upright.requiresPixelTransform)
        assertFalse(upright.isQuarterTurn)
        assertFalse(upright.isMirrored)
        assertEquals(0, upright.normalizedRotationDegrees)
        assertEquals(CaptureRotation.EXIF_NORMAL, upright.exifTag)
    }

    @Test
    fun sensorOrientationHelpersNormalizeAnglesAndMirroring() {
        val identity = PixelOrientation.Sensor(rotationDegrees = 0, mirrored = false)
        assertFalse(identity.requiresPixelTransform)
        assertFalse(identity.isQuarterTurn)
        assertEquals(CaptureRotation.EXIF_NORMAL, identity.exifTag)

        val portrait = PixelOrientation.Sensor(rotationDegrees = 90, mirrored = false)
        assertTrue(portrait.requiresPixelTransform)
        assertTrue(portrait.isQuarterTurn)
        assertEquals(90, portrait.normalizedRotationDegrees)
        assertEquals(CaptureRotation.EXIF_ROTATE_90, portrait.exifTag)

        val upsideDown = PixelOrientation.Sensor(rotationDegrees = 180, mirrored = false)
        assertTrue(upsideDown.requiresPixelTransform)
        assertFalse(upsideDown.isQuarterTurn)
        assertEquals(CaptureRotation.EXIF_ROTATE_180, upsideDown.exifTag)

        val landscapeRight = PixelOrientation.Sensor(rotationDegrees = 270, mirrored = false)
        assertTrue(landscapeRight.requiresPixelTransform)
        assertTrue(landscapeRight.isQuarterTurn)
        assertEquals(CaptureRotation.EXIF_ROTATE_270, landscapeRight.exifTag)

        val negQuarter = PixelOrientation.Sensor(rotationDegrees = -90, mirrored = false)
        assertEquals(270, negQuarter.normalizedRotationDegrees)
        assertTrue(negQuarter.isQuarterTurn)
        assertEquals(CaptureRotation.EXIF_ROTATE_270, negQuarter.exifTag)

        val overTurn = PixelOrientation.Sensor(rotationDegrees = 450, mirrored = false)
        assertEquals(90, overTurn.normalizedRotationDegrees)
        assertTrue(overTurn.isQuarterTurn)
    }

    @Test
    fun sensorMirroredOrientationProducesFlipCarryingExifTags() {
        assertEquals(
            CaptureRotation.EXIF_FLIP_HORIZONTAL,
            PixelOrientation.Sensor(0, mirrored = true).exifTag,
        )
        assertTrue(PixelOrientation.Sensor(0, mirrored = true).requiresPixelTransform)

        assertEquals(
            CaptureRotation.EXIF_TRANSPOSE,
            PixelOrientation.Sensor(90, mirrored = true).exifTag,
        )
        assertEquals(
            CaptureRotation.EXIF_FLIP_VERTICAL,
            PixelOrientation.Sensor(180, mirrored = true).exifTag,
        )
        assertEquals(
            CaptureRotation.EXIF_TRANSVERSE,
            PixelOrientation.Sensor(270, mirrored = true).exifTag,
        )
    }

    @Test
    fun aspectRatioRequiresCropHonorsQuarterTurnSensorGeometry() {
        val sensor4x3 = StillDimensions(4000, 3000)
        val portrait90 = PixelOrientation.Sensor(90, mirrored = false)
        val upright4x3 = StillDimensions(3000, 4000)

        assertFalse(CameraAspectRatio.RATIO_4_3.requiresCrop(sensor4x3, portrait90))
        assertFalse(CameraAspectRatio.RATIO_4_3.requiresCrop(upright4x3, PixelOrientation.Upright))

        assertTrue(CameraAspectRatio.RATIO_16_9.requiresCrop(sensor4x3, portrait90))
        assertTrue(CameraAspectRatio.RATIO_3_2.requiresCrop(sensor4x3, portrait90))
        assertTrue(CameraAspectRatio.RATIO_1_1.requiresCrop(sensor4x3, portrait90))

        // Landscape 4:3 (0° or 180° rotation) already matches 4:3 horizontally -> no crop!
        assertFalse(CameraAspectRatio.RATIO_4_3.requiresCrop(sensor4x3, PixelOrientation.Sensor(0, false)))
        assertFalse(CameraAspectRatio.RATIO_4_3.requiresCrop(sensor4x3, PixelOrientation.Sensor(180, false)))
        assertTrue(CameraAspectRatio.RATIO_16_9.requiresCrop(sensor4x3, PixelOrientation.Sensor(0, false)))
        assertTrue(CameraAspectRatio.RATIO_1_1.requiresCrop(sensor4x3, PixelOrientation.Sensor(0, false)))

        // 16px macroblock-aligned 4:3 sensor (e.g. Pixel 4080x3072) stays pass-through (<1% delta).
        assertFalse(CameraAspectRatio.RATIO_4_3.requiresCrop(StillDimensions(4080, 3072), portrait90))
        // Full-screen 19.5:9 HAL output (2336x1080) must be cropped to 4:3.
        assertTrue(CameraAspectRatio.RATIO_4_3.requiresCrop(StillDimensions(2336, 1080), portrait90))
    }

    @Test
    fun colorAdjustmentsAndMetaHoldPureValues() {
        assertTrue(ColorAdjustments.NONE.isIdentity)
        assertFalse(ColorAdjustments(warmth = 0.25f, shadows = 0f).isIdentity)
        assertFalse(ColorAdjustments(warmth = 0f, shadows = -0.1f).isIdentity)

        val coords = CaptureCoordinates(latitude = 37.4845, longitude = -122.1477, altitude = 12.5, accuracy = 4.0f)
        val meta =
            CapturedStillMeta(
                timestampMs = FIXED_CAPTURE_TS_MS,
                location = coords,
                tag = StillSourceTag.ULTRA_HDR_JPEG_R,
            )
        assertEquals(FIXED_CAPTURE_TS_MS, meta.timestampMs)
        assertEquals(coords, meta.location)
        assertEquals(StillSourceTag.ULTRA_HDR_JPEG_R, meta.tag)
    }

    @Test
    fun planStillPipelineSelectsPassThroughForPlainAndUltraHdrJpeg() {
        val sensor4x3 = StillDimensions(4000, 3000)
        val portrait90 = PixelOrientation.Sensor(90, mirrored = true)

        val plainJpeg =
            StillProcessingSpec(
                format = StillFormat.JPEG,
                cropAspect = CameraAspectRatio.RATIO_4_3,
            )
        assertEquals(
            StillSaveStage.PASS_THROUGH_JPEG,
            planStillPipeline(plainJpeg, portrait90, hasGainMap = false, frameDimensions = sensor4x3),
        )

        val ultraHdrJpeg = plainJpeg.copy(isUltraHdrSource = true, motionPhotoEnabled = true)
        assertEquals(
            StillSaveStage.PASS_THROUGH_JPEG,
            planStillPipeline(ultraHdrJpeg, portrait90, hasGainMap = true, frameDimensions = sensor4x3),
        )
    }

    @Test
    fun planStillPipelineSelectsDecodedForCropBokehOrColor() {
        val sensor4x3 = StillDimensions(4000, 3000)
        val portrait90 = PixelOrientation.Sensor(90, mirrored = false)

        val croppedHdr =
            StillProcessingSpec(
                format = StillFormat.AVIF,
                cropAspect = CameraAspectRatio.RATIO_16_9,
                isUltraHdrSource = true,
            )
        assertEquals(
            StillSaveStage.DECODED_PIPELINE,
            planStillPipeline(croppedHdr, portrait90, hasGainMap = true, frameDimensions = sensor4x3),
        )

        val bokehSpec =
            StillProcessingSpec(
                format = StillFormat.JPEG,
                cropAspect = CameraAspectRatio.RATIO_4_3,
                portraitBokeh = true,
            )
        assertEquals(
            StillSaveStage.DECODED_PIPELINE,
            planStillPipeline(bokehSpec, portrait90, hasGainMap = false, frameDimensions = sensor4x3),
        )

        val colorSpec =
            StillProcessingSpec(
                format = StillFormat.JPEG,
                cropAspect = CameraAspectRatio.RATIO_4_3,
                colorAdjustments = ColorAdjustments(warmth = 0.5f, shadows = 0f),
            )
        assertEquals(
            StillSaveStage.DECODED_PIPELINE,
            planStillPipeline(colorSpec, portrait90, hasGainMap = false, frameDimensions = sensor4x3),
        )

        val unknownDimsCrop =
            StillProcessingSpec(
                format = StillFormat.JPEG,
                cropAspect = CameraAspectRatio.RATIO_4_3,
            )
        assertEquals(
            StillSaveStage.DECODED_PIPELINE,
            planStillPipeline(unknownDimsCrop, portrait90, hasGainMap = false, frameDimensions = null),
        )
    }

    @Test
    fun planStillPipelineHandlesAvifSdrUltraHdrAndFallbacks() {
        val sensor4x3 = StillDimensions(4000, 3000)
        val portrait90 = PixelOrientation.Sensor(90, mirrored = false)

        val sdrAvif =
            StillProcessingSpec(
                format = StillFormat.AVIF,
                cropAspect = CameraAspectRatio.RATIO_4_3,
                isUltraHdrSource = false,
            )
        assertEquals(
            StillSaveStage.DECODED_PIPELINE,
            planStillPipeline(
                spec = sdrAvif,
                orientation = portrait90,
                hasGainMap = false,
                frameDimensions = sensor4x3,
                avifAvailable = true,
            ),
        )

        val hdrAvif = sdrAvif.copy(isUltraHdrSource = true, motionPhotoEnabled = true)
        assertEquals(
            StillSaveStage.ULTRA_HDR_AVIF,
            planStillPipeline(
                spec = hdrAvif,
                orientation = portrait90,
                hasGainMap = true,
                frameDimensions = sensor4x3,
                avifAvailable = true,
            ),
        )

        assertEquals(
            StillSaveStage.PASS_THROUGH_JPEG,
            planStillPipeline(
                spec = hdrAvif,
                orientation = portrait90,
                hasGainMap = false,
                frameDimensions = sensor4x3,
                avifAvailable = true,
            ),
        )

        assertEquals(
            StillSaveStage.PASS_THROUGH_JPEG,
            planStillPipeline(
                spec = sdrAvif,
                orientation = portrait90,
                hasGainMap = false,
                frameDimensions = sensor4x3,
                avifAvailable = false,
            ),
        )
        assertEquals(
            StillSaveStage.PASS_THROUGH_JPEG,
            planStillPipeline(
                spec = hdrAvif,
                orientation = portrait90,
                hasGainMap = true,
                frameDimensions = sensor4x3,
                avifAvailable = false,
            ),
        )
    }

    private companion object {
        const val FIXED_CAPTURE_TS_MS = 1_765_432_100_000L
    }
}
