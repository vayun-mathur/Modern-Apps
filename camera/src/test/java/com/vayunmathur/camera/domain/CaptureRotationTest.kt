package com.vayunmathur.camera.domain

import com.vayunmathur.camera.platform.camera2.StillCapturePlanner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The full capture-rotation table: 4 physical display rotations × 2
 * facings × the two sensor orientations phones ship (90/270), plus
 * the portrait-locked icon/angle conversions and the per-format EXIF
 * convention. Expected values follow the Camera2 contract
 * (BACK: sensor − display; FRONT: sensor + display).
 */
class CaptureRotationTest {

    private val displays = listOf(0, 90, 180, 270)

    @Test fun backSensor90FullTable() {
        assertEquals(
            listOf(90, 0, 270, 180),
            displays.map { CaptureRotation.rotationDegrees(90, it, LensFacing.BACK) },
        )
    }

    @Test fun backSensor270FullTable() {
        assertEquals(
            listOf(270, 180, 90, 0),
            displays.map { CaptureRotation.rotationDegrees(270, it, LensFacing.BACK) },
        )
    }

    @Test fun frontSensor270FullTable() {
        assertEquals(
            listOf(270, 0, 90, 180),
            displays.map { CaptureRotation.rotationDegrees(270, it, LensFacing.FRONT) },
        )
    }

    @Test fun frontSensor90FullTable() {
        assertEquals(
            listOf(90, 180, 270, 0),
            displays.map { CaptureRotation.rotationDegrees(90, it, LensFacing.FRONT) },
        )
    }

    @Test fun stillPlannerAgreesForBothFacings() {
        // The still planner is the capture path's entry to the same
        // decision: it must agree with AnalysisRotation/CaptureRotation
        // for every cell, front included (the old back-only planner
        // disagreed at front display 90/270 by 180 degrees).
        for (sensor in listOf(90, 270)) {
            for (display in displays) {
                for (facing in LensFacing.entries) {
                    assertEquals(
                        CaptureRotation.rotationDegrees(sensor, display, facing),
                        StillCapturePlanner.jpegRotationDegrees(sensor, display, facing),
                        "sensor=$sensor display=$display facing=$facing",
                    )
                    assertEquals(
                        CaptureRotation.rotationDegrees(sensor, display, facing),
                        AnalysisRotation.rotationDegrees(sensor, display, facing),
                        "analysis sensor=$sensor display=$display facing=$facing",
                    )
                }
            }
        }
    }

    @Test fun iconRotationInvertsToDisplayRotation() {
        // Portrait-locked icons rotate clockwise to stay upright for
        // the user; the capture display rotation is the inverse.
        assertEquals(0, CaptureRotation.displayRotationDegrees(0))
        assertEquals(90, CaptureRotation.displayRotationDegrees(270))
        assertEquals(180, CaptureRotation.displayRotationDegrees(180))
        assertEquals(270, CaptureRotation.displayRotationDegrees(90))
        assertEquals(90, CaptureRotation.displayRotationDegrees(-90))
    }

    @Test fun orientationAngleQuadrantsMatchIconConversion() {
        // For every quadrant, the listener angle must land on the same
        // display rotation the icon state converts to.
        val cases = mapOf(0 to 0, 90 to 90, 180 to 180, 270 to 270, 359 to 0, 44 to 0, 45 to 90)
        for ((angle, expected) in cases) {
            assertEquals(expected, CaptureRotation.displayRotationForOrientationAngle(angle), "angle=$angle")
        }
        assertNull(CaptureRotation.displayRotationForOrientationAngle(-1))
    }

    // -- Per-format metadata convention ------------------------------------

    @Test fun jpegExifCarriesPureRotationForUnmirroredPixels() {
        assertEquals(CaptureRotation.EXIF_NORMAL, CaptureRotation.exifOrientation(0, false, false))
        assertEquals(CaptureRotation.EXIF_ROTATE_90, CaptureRotation.exifOrientation(90, false, false))
        assertEquals(CaptureRotation.EXIF_ROTATE_180, CaptureRotation.exifOrientation(180, false, false))
        assertEquals(CaptureRotation.EXIF_ROTATE_270, CaptureRotation.exifOrientation(270, false, false))
    }

    @Test fun jpegExifCarriesFlipForMirroredRawPixels() {
        // Rotate-then-flip is a single combined EXIF orientation.
        assertEquals(CaptureRotation.EXIF_FLIP_HORIZONTAL, CaptureRotation.exifOrientation(0, true, false))
        assertEquals(CaptureRotation.EXIF_TRANSPOSE, CaptureRotation.exifOrientation(90, true, false))
        assertEquals(CaptureRotation.EXIF_FLIP_VERTICAL, CaptureRotation.exifOrientation(180, true, false))
        assertEquals(CaptureRotation.EXIF_TRANSVERSE, CaptureRotation.exifOrientation(270, true, false))
    }

    @Test fun jpegExifInvertsRotationForAlreadyMirroredPixels() {
        // Processed (portrait/colour) bitmaps were flipped in sensor
        // space already: the tag carries rotate(-theta) and no flip.
        assertEquals(CaptureRotation.EXIF_NORMAL, CaptureRotation.exifOrientation(0, true, true))
        assertEquals(CaptureRotation.EXIF_ROTATE_270, CaptureRotation.exifOrientation(90, true, true))
        assertEquals(CaptureRotation.EXIF_ROTATE_180, CaptureRotation.exifOrientation(180, true, true))
        assertEquals(CaptureRotation.EXIF_ROTATE_90, CaptureRotation.exifOrientation(270, true, true))
    }

    @Test fun bakedFormatsCarryNoRotation() {
        // AVIF / night / pano pixels are baked upright: their
        // orientation is Normal, exactly what buildAvifExifTiff stamps.
        assertEquals(
            CaptureRotation.EXIF_NORMAL,
            CaptureRotation.exifOrientation(0, mirrored = false, pixelsAlreadyMirrored = false),
        )
    }
}
