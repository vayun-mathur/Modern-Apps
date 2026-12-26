package com.vayunmathur.measure.ui

import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.measure.data.model.MeasurementKind
import com.vayunmathur.measure.data.model.SavedMeasurement
import com.vayunmathur.measure.data.model.UnitSystem
import com.vayunmathur.measure.domain.HeldOrientation
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.platform.CompassActions
import com.vayunmathur.measure.platform.CompassUiState
import com.vayunmathur.measure.platform.DiagnosticsActions
import com.vayunmathur.measure.platform.DiagnosticsUiState
import com.vayunmathur.measure.platform.LevelActions
import com.vayunmathur.measure.platform.LevelUiState
import com.vayunmathur.measure.platform.RulerUiState
import com.vayunmathur.measure.platform.SavedActions
import com.vayunmathur.measure.platform.SavedUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic state-driven on-device E2E tests for Compass, Level, Ruler,
 * Saved Measurements, and Diagnostics.
 *
 * Hosts each real Compose screen inside [androidx.activity.ComponentActivity]
 * and drives every control with real [androidx.test.uiautomator.UiDevice] touch
 * and accessibility queries, exercising hardware-dependent postures and states
 * reliably on a headless `Medium_Phone` emulator.
 */
@RunWith(AndroidJUnit4::class)
class MeasureToolsStateE2eTest {
    private val harness = MeasureE2eHarness()

    @Test
    fun compass_trueAndMagneticNorth_holdRelease_tiltAndLowAccuracyBanner() {
        val state =
            mutableStateOf(
                CompassUiState(
                    azimuthTrueDeg = 90.0,
                    azimuthMagDeg = 85.0,
                    declinationDeg = 5.0,
                    useTrueNorth = true,
                    hasLocation = true,
                    accuracy = 1,
                    heldBearingDeg = null,
                    tiltWarning = true,
                ),
            )
        val actions =
            object : CompassActions {
                override fun setUseTrueNorth(v: Boolean) {
                    state.value = state.value.copy(useTrueNorth = v)
                }

                override fun holdBearing() {
                    val s = state.value
                    val bearing = if (s.useTrueNorth && s.hasLocation) s.azimuthTrueDeg else s.azimuthMagDeg
                    state.value = s.copy(heldBearingDeg = bearing)
                }

                override fun clearHeldBearing() {
                    state.value = state.value.copy(heldBearingDeg = null)
                }
            }

        harness.composeInActivity { CompassContent(state = state.value, actions = actions) }.use { scenario ->
            // True north + declination + tilt warning + low-accuracy calibration banner.
            harness.assertText("090° E")
            harness.assertText("True north")
            harness.assertText("Declination ${Units.formatAngle(5.0)}")
            harness.assertText("Hold flat for accurate bearing")
            harness.assertText("Low compass accuracy")
            harness.assertText("Move in a figure 8 to calibrate")
            harness.assertDesc("Compass dial pointing 090° E")
            harness.assertControlEnabled(By.text("Show magnetic"), expectedEnabled = true, label = "Show magnetic")

            // Toggle to magnetic north -> heading switches from 090° E to 085° E.
            harness.clickText("Show magnetic")
            harness.assertText("085° E")
            harness.assertText("Magnetic north")
            harness.assertText("Show true north")

            // Hold bearing -> button flips to Release bearing and dial description records held angle.
            harness.clickText("Hold bearing")
            harness.assertText("Release bearing")
            harness.assertDesc("Compass dial pointing 085° E, held bearing 085°")

            // Release bearing -> button returns to Hold bearing.
            harness.clickText("Release bearing")
            harness.assertText("Hold bearing")
            harness.assertDesc("Compass dial pointing 085° E")

            // Toggle back to true north.
            harness.clickText("Show true north")
            harness.assertText("090° E")
            harness.assertText("True north")

            // Without location + high accuracy + flat: magnetic fallback, banners gone, north toggle disabled.
            scenario.onActivity {
                state.value =
                    state.value.copy(
                        hasLocation = false,
                        accuracy = 3,
                        tiltWarning = false,
                    )
            }
            harness.assertText("085° E")
            harness.assertText("Magnetic north")
            harness.assertText("No location — magnetic north only")
            harness.assertNoText("Hold flat for accurate bearing")
            harness.assertNoText("Low compass accuracy")
            harness.assertControlEnabled(By.text("Show magnetic"), expectedEnabled = false, label = "Show magnetic")
        }
    }

    @Test
    fun level_flatAndAllEdgeOrientations_andCalibrationToggle() {
        val state =
            mutableStateOf(
                LevelUiState(
                    pitchDeg = 0.1,
                    rollDeg = -0.2,
                    edgeAngleDeg = 0.0,
                    isFlat = true,
                    orientation = HeldOrientation.Flat,
                    isCalibrated = false,
                ),
            )
        val actions =
            object : LevelActions {
                override fun calibrateZero() {
                    state.value =
                        state.value.copy(isCalibrated = true, pitchDeg = 0.0, rollDeg = 0.0, edgeAngleDeg = 0.0)
                }

                override fun clearCalibration() {
                    state.value = state.value.copy(isCalibrated = false)
                }
            }

        harness.composeInActivity { LevelContent(state = state.value, actions = actions) }.use { scenario ->
            // Flat surface mode within level tolerance.
            val flatReadout = "${Units.formatAngle(0.1)} / ${Units.formatAngle(-0.2)}"
            harness.assertText(flatReadout)
            harness.assertText("Surface level")
            harness.assertDesc(
                "Surface level bubble, pitch ${Units.formatAngle(0.1)}, roll ${Units.formatAngle(-0.2)}",
            )

            // Calibrate zero -> zeroed state -> clear calibration.
            harness.clickText("Set zero here")
            harness.assertText("Clear calibration")
            harness.assertText("Zeroed to reference surface")
            harness.clickText("Clear calibration")
            harness.assertText("Set zero here")
            harness.assertNoText("Zeroed to reference surface")

            // Every HeldOrientation in single-axis edge mode renders its caption, angle, and bubble semantics.
            val cases =
                listOf(
                    Triple(HeldOrientation.Portrait, 12.5, "Portrait"),
                    Triple(HeldOrientation.PortraitUpsideDown, -8.0, "Portrait, upside down"),
                    Triple(HeldOrientation.LandscapeLeft, 3.4, "Landscape, left edge down"),
                    Triple(HeldOrientation.LandscapeRight, -22.1, "Landscape, right edge down"),
                    Triple(HeldOrientation.Flat, 0.0, "Flat"),
                )
            for ((orientation, angle, expectedCaption) in cases) {
                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            isFlat = false,
                            orientation = orientation,
                            edgeAngleDeg = angle,
                            uiRotationDeg = 0f,
                        )
                }
                val formatted = Units.formatAngle(angle)
                harness.assertText(formatted)
                harness.assertText(expectedCaption)
                harness.assertDesc("Edge level bubble, $formatted")
            }
        }
    }

    @Test
    fun ruler_metricImperialFractionalDecimal_andDragUpdatesReadout() {
        val state =
            mutableStateOf(
                RulerUiState(
                    pixelsPerMm = 10f,
                    unitSystem = UnitSystem.Metric,
                    useFractionalInches = true,
                ),
            )

        harness.composeInActivity { RulerContent(state = state.value) }.use { scenario ->
            harness.assertText("Ruler")
            harness.assertText("Drag the line; read against either edge")
            val scale = harness.assertDesc("On-screen ruler, drag vertically to measure")

            // Capture initial metric reading, drag marker significantly upward, verify reading changed.
            val initialReading = findRulerReadingText(listOf(" mm", " m"))
            assertNotNull("initial metric ruler reading missing", initialReading)

            val b = scale.visibleBounds
            harness.device.swipe(
                b.centerX(),
                b.top + b.height() / 2,
                b.centerX(),
                b.top + (b.height() * 0.15).toInt(),
                20,
            )
            harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)
            val afterDrag = findRulerReadingText(listOf(" mm", " m"))
            assertNotNull("metric ruler reading missing after drag", afterDrag)
            assertNotEquals("dragging ruler marker should update formatted length", initialReading, afterDrag)

            // Switch to Imperial fractional inches -> reading uses tape-measure quote syntax.
            scenario.onActivity {
                state.value = state.value.copy(unitSystem = UnitSystem.Imperial, useFractionalInches = true)
            }
            harness.assertTextContains("\"")

            // Switch to Imperial decimal inches -> reading uses in / ft syntax.
            scenario.onActivity {
                state.value = state.value.copy(unitSystem = UnitSystem.Imperial, useFractionalInches = false)
            }
            assertNotNull(
                "expected decimal imperial reading (' in' or ' ft')",
                harness.anyOfTexts(listOf(" in", " ft")),
            )
        }
    }

    @Test
    fun savedMeasurements_populatedUnitConversionRenameDeleteAndEmptyState() {
        val initialItems =
            listOf(
                SavedMeasurement(1L, "Door width", MeasurementKind.Distance, 0.9, MeasureE2eHarness.FIXED_EPOCH_MS),
                SavedMeasurement(2L, "Room floor", MeasurementKind.Area, 12.5, MeasureE2eHarness.FIXED_EPOCH_MS + 1L),
                SavedMeasurement(
                    3L,
                    "Perimeter",
                    MeasurementKind.Perimeter,
                    14.2,
                    MeasureE2eHarness.FIXED_EPOCH_MS + 2L,
                ),
                SavedMeasurement(
                    4L,
                    "Corner angle",
                    MeasurementKind.Angle,
                    45.0,
                    MeasureE2eHarness.FIXED_EPOCH_MS + 3L,
                ),
                SavedMeasurement(
                    5L,
                    "Measurement",
                    MeasurementKind.Height,
                    2.75,
                    MeasureE2eHarness.FIXED_EPOCH_MS + 4L,
                ),
            )
        val state =
            mutableStateOf(
                SavedUiState(
                    measurements = initialItems,
                    unitSystem = UnitSystem.Metric,
                    useFractionalInches = true,
                ),
            )
        val backPressed = AtomicBoolean(false)
        val actions =
            object : SavedActions {
                override fun delete(id: Long) {
                    state.value = state.value.copy(measurements = state.value.measurements.filterNot { it.id == id })
                }

                override fun rename(
                    id: Long,
                    label: String,
                ) {
                    val trimmed = label.trim()
                    if (trimmed.isEmpty()) return
                    state.value =
                        state.value.copy(
                            measurements =
                                state.value.measurements.map { if (it.id == id) it.copy(label = trimmed) else it },
                        )
                }
            }

        harness
            .composeInActivity {
                SavedMeasurementsContent(
                    state = state.value,
                    actions = actions,
                    onBack = { backPressed.set(true) },
                )
            }.use { scenario ->
                // Metric formatting across all MeasurementKind variants including default label "Measurement".
                harness.assertText("Saved")
                harness.assertText("Door width")
                harness.assertText(Units.formatLength(0.9, UnitSystem.Metric))
                harness.assertText("Room floor")
                harness.assertText(Units.formatArea(12.5, UnitSystem.Metric))
                harness.assertText("Perimeter")
                harness.assertText(Units.formatLength(14.2, UnitSystem.Metric))
                harness.assertText("Corner angle")
                harness.assertText(Units.formatAngle(45.0))
                harness.assertText("Measurement")
                harness.assertText(Units.formatLength(2.75, UnitSystem.Metric))

                // Rename default-labelled item (and verify blank rename is ignored).
                scenario.onActivity {
                    actions.rename(5L, "   ")
                    actions.rename(5L, "Ceiling height")
                }
                harness.assertText("Ceiling height")
                harness.assertNoText("Measurement")

                // Imperial fractional conversion updates length & area rows; angle stays degrees.
                scenario.onActivity {
                    state.value = state.value.copy(unitSystem = UnitSystem.Imperial, useFractionalInches = true)
                }
                harness.assertText(Units.formatLength(0.9, UnitSystem.Imperial, fractionalInches = true))
                harness.assertText(Units.formatArea(12.5, UnitSystem.Imperial))
                harness.assertText(Units.formatAngle(45.0))

                // Imperial decimal conversion updates length rows to decimal ft/in.
                scenario.onActivity {
                    state.value = state.value.copy(unitSystem = UnitSystem.Imperial, useFractionalInches = false)
                }
                harness.assertText(Units.formatLength(0.9, UnitSystem.Imperial, fractionalInches = false))
                harness.assertText(Units.formatLength(14.2, UnitSystem.Imperial, fractionalInches = false))

                // Delete every item via the trailing Delete icon button -> honest empty state appears.
                repeat(initialItems.size) {
                    harness.clickDesc(MeasureE2eHarness.DESC_DELETE)
                }
                harness.assertText("No saved measurements")
                harness.assertText("Measure something in AR and tap save")

                harness.pressTopBarBack()
                assertTrue("expected Back button to invoke onBack", backPressed.get())
            }
    }

    @Test
    fun diagnostics_loadedAndUnavailableStates_andResetAction() {
        val resetCount = AtomicInteger(0)
        val state =
            mutableStateOf(
                DiagnosticsUiState(
                    featureCount = 180,
                    trackedCount = 142,
                    imuRateHz = 400.0,
                    frameRateHz = 30.0,
                    timestampSkewMs = 1.2,
                    nativeEngineAvailable = true,
                    focalPx = 1420.5,
                    principalPointPx = 320.0 to 240.0,
                    landmarkCount = 64,
                    scaleConfidence = 0.92,
                ),
            )
        val actions =
            object : DiagnosticsActions {
                override fun resetTracking() {
                    resetCount.incrementAndGet()
                    state.value =
                        DiagnosticsUiState(
                            nativeEngineAvailable = false,
                        )
                }
            }

        harness
            .composeInActivity {
                DiagnosticsContent(state = state.value, actions = actions)
            }.use {
                harness.assertText("Diagnostics")
                harness.assertText("loaded")
                harness.assertText("64")
                harness.assertText("0.92")
                harness.assertText("180")
                harness.assertText("142")
                harness.assertText("30.0 Hz")
                harness.scrollToText("400 Hz")
                harness.assertText("1.2 ms")
                harness.scrollToText("1420.5 px")
                harness.assertText("320.0, 240.0")

                harness.scrollToText("Reset tracking").click()
                harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)
                assertEquals("resetTracking should fire once", 1, resetCount.get())

                harness.scrollToTop()
                harness.assertText("unavailable")
                harness.assertText("0.00")
            }
    }

    private fun findRulerReadingText(suffixes: List<String>): String? {
        for (suffix in suffixes) {
            val match = harness.device.findObject(By.textContains(suffix))
            if (match != null && !match.text.isNullOrBlank()) {
                return match.text
            }
        }
        return null
    }
}
