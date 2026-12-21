package com.vayunmathur.camera.domain

import com.vayunmathur.camera.platform.camera2.StillCapturePlanner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Exhaustive capture-rotation verification (#932):
 * 4 physical holdings × 2 facings × 2 sensor orientations (90/270),
 * cross-checked against Android Camera2's official `JPEG_ORIENTATION`
 * formula (`BACK: (sensor + deviceOrientation) % 360`,
 * `FRONT: (sensor - deviceOrientation + 360) % 360`), plus typed
 * `DeviceOrientationAngle` / `DisplayRotation` / `SensorToUprightRotation`,
 * hysteresis across all 4 quadrant boundaries, and per-format EXIF tags.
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

    @Test fun allPhysicalHoldingsMatchAndroidCamera2OfficialSpec() {
        // Cross-check every physical holding (OrientationEventListener clockwise angle)
        // against Android's official Camera2 JPEG_ORIENTATION formula:
        // - BACK:  (sensor + deviceOrientation) % 360
        // - FRONT: (sensor - deviceOrientation + 360) % 360
        val holdings =
            listOf(
                0 to DisplayRotation.ROTATION_0, // Portrait (top edge up)
                90 to DisplayRotation.ROTATION_270, // Landscape 90° CW (right edge down)
                180 to DisplayRotation.ROTATION_180, // Upside down (bottom edge up)
                270 to DisplayRotation.ROTATION_90, // Landscape 90° CCW (left edge down)
            )
        for ((deviceAngle, expectedDisplay) in holdings) {
            val typed = DeviceOrientationAngle(deviceAngle)
            val display = typed.toDisplayRotation()
            assertEquals(expectedDisplay, display, "angle=$deviceAngle")
            assertEquals(expectedDisplay.degrees, expectedDisplay.iconRotationDegrees)
            assertEquals(deviceAngle, expectedDisplay.deviceOrientationCentreDegrees)

            for (sensor in listOf(90, 270)) {
                val expectedBack = (sensor + deviceAngle) % 360
                val expectedFront = (sensor - deviceAngle + 360) % 360
                assertEquals(
                    expectedBack,
                    CaptureRotation.rotationForDeviceOrientation(typed, sensor, LensFacing.BACK)?.degrees,
                    "BACK sensor=$sensor angle=$deviceAngle",
                )
                assertEquals(
                    expectedFront,
                    CaptureRotation.rotationForDeviceOrientation(typed, sensor, LensFacing.FRONT)?.degrees,
                    "FRONT sensor=$sensor angle=$deviceAngle",
                )
                assertEquals(
                    expectedBack,
                    StillCapturePlanner.jpegRotationDegrees(sensor, expectedDisplay.degrees, LensFacing.BACK),
                    "planner BACK sensor=$sensor angle=$deviceAngle",
                )
                assertEquals(
                    expectedFront,
                    StillCapturePlanner.jpegRotationDegrees(sensor, expectedDisplay.degrees, LensFacing.FRONT),
                    "planner FRONT sensor=$sensor angle=$deviceAngle",
                )
            }
        }
    }

    @Test fun stillPlannerAgreesForBothFacings() {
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

    @Test fun iconRotationEqualsDisplayRotation() {
        // Compose Modifier.rotate(icon) rotates clockwise by the exact same
        // counter-clockwise angle the display rotated (Surface.ROTATION_* * 90).
        assertEquals(0, CaptureRotation.displayRotationDegrees(0))
        assertEquals(90, CaptureRotation.displayRotationDegrees(90))
        assertEquals(180, CaptureRotation.displayRotationDegrees(180))
        assertEquals(270, CaptureRotation.displayRotationDegrees(270))
        assertEquals(270, CaptureRotation.displayRotationDegrees(-90))
    }

    @Test fun orientationAngleQuadrantsMapClockwiseToCounterClockwiseDisplay() {
        // OrientationEventListener 90° (CW, right edge down) -> ROTATION_270 (270°)
        // OrientationEventListener 270° (CCW, left edge down) -> ROTATION_90 (90°)
        val cases =
            mapOf(
                0 to 0,
                44 to 0,
                45 to 270,
                90 to 270,
                134 to 270,
                135 to 180,
                180 to 180,
                224 to 180,
                225 to 90,
                270 to 90,
                314 to 90,
                315 to 0,
                359 to 0,
            )
        for ((angle, expected) in cases) {
            assertEquals(expected, CaptureRotation.displayRotationForOrientationAngle(angle), "angle=$angle")
        }
        assertNull(CaptureRotation.displayRotationForOrientationAngle(-1))
    }

    // -- Quadrant hysteresis (#932) ----------------------------------------

    /** Folds listener angles through the stabiliser from [start]. */
    private fun committedQuadrants(
        start: Int?,
        angles: List<Int>,
    ): List<Int?> =
        angles
            .runningFold(start) { current, angle ->
                CaptureRotation.stableDisplayRotationForOrientationAngle(angle, current)
            }.drop(1)

    @Test fun oscillatingVerticalHoldsCannotFlipCommittedQuadrant() {
        assertEquals(
            listOf(0, 0, 0, 0),
            committedQuadrants(0, listOf(350, 10, 355, 5)),
        )
        assertEquals(
            listOf(180, 180, 180, 180),
            committedQuadrants(180, listOf(170, 190, 175, 185)),
        )
    }

    @Test fun boundaryStraddlingHoldCannotFlipQuadrantAtAnyBoundary() {
        // 45° boundary between portrait (display 0) and CW landscape (display 270)
        assertEquals(listOf(0, 0, 0, 0), committedQuadrants(0, listOf(40, 50, 42, 48)))
        assertEquals(listOf(270, 270, 270, 270), committedQuadrants(270, listOf(50, 40, 48, 42)))

        // 135° boundary between CW landscape (display 270) and upside-down (display 180)
        assertEquals(listOf(270, 270, 270, 270), committedQuadrants(270, listOf(130, 140, 132, 138)))
        assertEquals(listOf(180, 180, 180, 180), committedQuadrants(180, listOf(140, 130, 138, 132)))

        // 225° boundary between upside-down (display 180) and CCW landscape (display 90)
        assertEquals(listOf(180, 180, 180, 180), committedQuadrants(180, listOf(220, 230, 222, 228)))
        assertEquals(listOf(90, 90, 90, 90), committedQuadrants(90, listOf(230, 220, 228, 222)))

        // 315° boundary between CCW landscape (display 90) and portrait (display 0)
        assertEquals(listOf(90, 90, 90, 90), committedQuadrants(90, listOf(310, 320, 312, 318)))
        assertEquals(listOf(0, 0, 0, 0), committedQuadrants(0, listOf(320, 310, 318, 312)))
    }

    @Test fun quadrantCommitsOnlyWellInsideTheNewQuadrant() {
        // 55° is 10° past the 45° boundary (35° from CW landscape centre 90° -> display 270): commit.
        assertEquals(270, CaptureRotation.stableDisplayRotationForOrientationAngle(55, 0))
        assertEquals(270, CaptureRotation.stableDisplayRotationForOrientationAngle(54, 270))
        // Back across 45°: 40° holds 270, 35° (10° past boundary) commits 0.
        assertEquals(270, CaptureRotation.stableDisplayRotationForOrientationAngle(40, 270))
        assertEquals(0, CaptureRotation.stableDisplayRotationForOrientationAngle(35, 270))

        // 305° is 10° past the 315° boundary (35° from CCW landscape centre 270° -> display 90): commit.
        assertEquals(90, CaptureRotation.stableDisplayRotationForOrientationAngle(305, 0))
        assertEquals(90, CaptureRotation.stableDisplayRotationForOrientationAngle(320, 90))
        assertEquals(0, CaptureRotation.stableDisplayRotationForOrientationAngle(325, 90))

        // Upside-down commits from either portrait or landscape.
        assertEquals(180, CaptureRotation.stableDisplayRotationForOrientationAngle(180, 0))
        assertEquals(180, CaptureRotation.stableDisplayRotationForOrientationAngle(145, 270))
        assertEquals(180, CaptureRotation.stableDisplayRotationForOrientationAngle(215, 90))
    }

    @Test fun unknownAngleHoldsCommittedQuadrant() {
        assertEquals(180, CaptureRotation.stableDisplayRotationForOrientationAngle(-1, 180))
        assertEquals(0, CaptureRotation.stableDisplayRotationForOrientationAngle(-1, 0))
        assertNull(CaptureRotation.stableDisplayRotationForOrientationAngle(-1, null))
        assertEquals(180, CaptureRotation.stableDisplayRotationForOrientationAngle(200, null))
        assertEquals(0, CaptureRotation.stableDisplayRotationForOrientationAngle(10, null))
        assertEquals(
            listOf(270, 270, 270),
            committedQuadrants(270, listOf(-1, -1, 100)),
        )
    }

    // -- Per-format metadata convention ------------------------------------

    @Test fun jpegExifCarriesPureRotationForUnmirroredPixels() {
        assertEquals(CaptureRotation.EXIF_NORMAL, CaptureRotation.exifOrientation(0, false, false))
        assertEquals(CaptureRotation.EXIF_ROTATE_90, CaptureRotation.exifOrientation(90, false, false))
        assertEquals(CaptureRotation.EXIF_ROTATE_180, CaptureRotation.exifOrientation(180, false, false))
        assertEquals(CaptureRotation.EXIF_ROTATE_270, CaptureRotation.exifOrientation(270, false, false))
    }

    @Test fun jpegExifCarriesFlipForMirroredRawPixels() {
        assertEquals(CaptureRotation.EXIF_FLIP_HORIZONTAL, CaptureRotation.exifOrientation(0, true, false))
        assertEquals(CaptureRotation.EXIF_TRANSPOSE, CaptureRotation.exifOrientation(90, true, false))
        assertEquals(CaptureRotation.EXIF_FLIP_VERTICAL, CaptureRotation.exifOrientation(180, true, false))
        assertEquals(CaptureRotation.EXIF_TRANSVERSE, CaptureRotation.exifOrientation(270, true, false))
    }

    @Test fun jpegExifInvertsRotationForAlreadyMirroredPixels() {
        assertEquals(CaptureRotation.EXIF_NORMAL, CaptureRotation.exifOrientation(0, true, true))
        assertEquals(CaptureRotation.EXIF_ROTATE_270, CaptureRotation.exifOrientation(90, true, true))
        assertEquals(CaptureRotation.EXIF_ROTATE_180, CaptureRotation.exifOrientation(180, true, true))
        assertEquals(CaptureRotation.EXIF_ROTATE_90, CaptureRotation.exifOrientation(270, true, true))
    }

    @Test fun bakedFormatsCarryNoRotation() {
        assertEquals(
            CaptureRotation.EXIF_NORMAL,
            SensorToUprightRotation(0).exifOrientation(mirrored = false, pixelsAlreadyMirrored = false),
        )
    }
}
