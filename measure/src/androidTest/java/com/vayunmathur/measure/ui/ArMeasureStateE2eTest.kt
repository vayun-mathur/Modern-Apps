package com.vayunmathur.measure.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.measure.data.model.Anchor
import com.vayunmathur.measure.data.model.MeasurementKind
import com.vayunmathur.measure.data.model.SavedMeasurement
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.data.model.UnitSystem
import com.vayunmathur.measure.domain.ArFlowState
import com.vayunmathur.measure.domain.ArUnavailableReason
import com.vayunmathur.measure.domain.HitCandidate
import com.vayunmathur.measure.domain.HitKind
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.domain.Vec3
import com.vayunmathur.measure.platform.ArMeasureActions
import com.vayunmathur.measure.platform.ArMeasureUiState
import com.vayunmathur.measure.platform.recomputedImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic state-driven on-device E2E tests for AR Measure (`ArMeasureContent`,
 * `ArOverlay`, `ArReadoutCard`) without requiring real camera or VIO hardware:
 * - Every `ArUnavailableReason` plus camera-permission-denied fallback & Open ruler exit
 * - Every `ArFlowState` and legacy `NoSession` quality banner, timeout `FallbackCard`
 *   ("Use the ruler instead", "Open ruler", "Try again")
 * - Full distance -> multi-segment polyline -> closed polygon area/perimeter workflow
 *   including point placement (button + reticle overlay tap), individual point chip
 *   removal, Undo, Clear, Save (+ "Saved" snackbar), and Metric/Imperial unit conversion
 * - Non-planar closed polygon ("Not flat — area unavailable")
 * - Android XR session rendering without phone camera permission
 */
@RunWith(AndroidJUnit4::class)
class ArMeasureStateE2eTest {
    private val harness = MeasureE2eHarness()

    @Test
    fun ar_allUnavailableReasons_andOpenRulerExit() {
        val openRulerClicks = AtomicInteger(0)
        val state =
            mutableStateOf(
                ArMeasureUiState(
                    flowState = ArFlowState.Unavailable(ArUnavailableReason.NativeEngineMissing),
                    cameraPermissionGranted = true,
                ),
            )

        harness
            .composeInActivity {
                ArMeasureContent(
                    state = state.value,
                    actions = ArMeasureActions.Noop,
                    onOpenRuler = { openRulerClicks.incrementAndGet() },
                )
            }.use { scenario ->
                val reasonMessages =
                    listOf(
                        ArUnavailableReason.NativeEngineMissing to "AR tracking isn't available on this device.",
                        ArUnavailableReason.CameraPermissionDenied to "Camera access required for AR.",
                        ArUnavailableReason.CameraTimestampMismatch to "Camera and motion sensors can't sync for AR.",
                        ArUnavailableReason.MotionSensorsMissing to "Motion sensors required for AR.",
                    )
                for ((index, pair) in reasonMessages.withIndex()) {
                    val (reason, expectedMessage) = pair
                    scenario.onActivity {
                        state.value =
                            ArMeasureUiState(
                                flowState = ArFlowState.Unavailable(reason),
                                cameraPermissionGranted = true,
                            )
                    }
                    harness.assertText("AR measure unavailable")
                    harness.assertText(expectedMessage)
                    harness.clickText("Open ruler")
                    assertEquals("Open ruler should fire for $reason", index + 1, openRulerClicks.get())
                }

                // Missing camera permission with NoSession also shows camera unavailable notice.
                scenario.onActivity {
                    state.value =
                        ArMeasureUiState(
                            flowState = ArFlowState.NoSession,
                            cameraPermissionGranted = false,
                            xrSessionActive = false,
                        )
                }
                harness.assertText("AR measure unavailable")
                harness.assertText("Camera access required for AR.")
            }
    }

    @Test
    fun ar_allTrackingFlowStates_bannersTimeoutsAndFallbackCard() {
        val resetClicks = AtomicInteger(0)
        val openRulerClicks = AtomicInteger(0)
        val sampleHit = HitCandidate(HitKind.Plane, Vec3(0.0, 0.0, 1.5), distanceM = 1.5, normalDotUp = 1.0)
        val state =
            mutableStateOf(
                ArMeasureUiState(
                    quality = TrackingQuality.Initialising,
                    flowState = ArFlowState.NoSession,
                    cameraPermissionGranted = true,
                ),
            )
        val actions =
            object : ArMeasureActions {
                override fun resetTracking() {
                    resetClicks.incrementAndGet()
                }
            }

        harness
            .composeInActivity {
                ArMeasureContent(
                    state = state.value,
                    actions = actions,
                    onOpenRuler = { openRulerClicks.incrementAndGet() },
                )
            }.use { scenario ->
                // Legacy NoSession banners across all TrackingQuality values + hasPlane.
                harness.assertText("Move sideways to start tracking")

                scenario.onActivity {
                    state.value = state.value.copy(quality = TrackingQuality.Limited, flowState = ArFlowState.NoSession)
                }
                harness.assertText("Weak tracking — move slowly")

                scenario.onActivity {
                    state.value = state.value.copy(quality = TrackingQuality.Lost, flowState = ArFlowState.NoSession)
                }
                harness.assertText("Tracking lost — point at a textured surface")

                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Good,
                            hasPlane = false,
                            flowState = ArFlowState.NoSession,
                        )
                }
                harness.assertText("Ready — no surface found yet")

                scenario.onActivity {
                    state.value = state.value.copy(hasPlane = true, flowState = ArFlowState.NoSession)
                }
                harness.assertText("Ready — tap to place points")

                // Typed Scanning (initialising & limited) — Place point disabled.
                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Initialising,
                            flowState = ArFlowState.Scanning(timedOut = false),
                        )
                }
                harness.assertText("Move slowly sideways to scan")
                harness.assertControlEnabled(By.text("Place point"), expectedEnabled = false, label = "Place point")

                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Limited,
                            flowState = ArFlowState.Scanning(timedOut = false),
                        )
                }
                harness.assertText("Weak tracking — move slowly")

                // Scanning timeout -> FallbackCard with Open ruler + Try again.
                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Initialising,
                            flowState = ArFlowState.Scanning(timedOut = true),
                        )
                }
                harness.assertText("No tracking — check light and texture")
                harness.assertText("Use the ruler instead")
                harness.clickText("Try again")
                assertEquals("Try again should reset tracking on scan timeout", 1, resetClicks.get())
                harness.clickText("Open ruler")
                assertEquals("Open ruler should fire from scan timeout fallback", 1, openRulerClicks.get())

                // Searching -> reticle searching accessibility description, Place point disabled.
                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Good,
                            flowState = ArFlowState.Searching,
                        )
                }
                harness.assertText("Point at a surface")
                harness.assertDescContains("searching for a surface")
                harness.assertControlEnabled(By.text("Place point"), expectedEnabled = false, label = "Place point")

                // TrackingLost (active and timed out -> FallbackCard).
                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Lost,
                            flowState = ArFlowState.TrackingLost(timedOut = false),
                        )
                }
                harness.assertText("Tracking lost — point at a textured surface")
                harness.assertNoText("Use the ruler instead")

                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Lost,
                            flowState = ArFlowState.TrackingLost(timedOut = true),
                        )
                }
                harness.assertText("Tracking didn't recover")
                harness.assertText("Use the ruler instead")
                harness.clickText("Try again")
                assertEquals("Try again should reset tracking on lost timeout", 2, resetClicks.get())

                // Ready -> Place point enabled and overlay accessibility announces ready.
                scenario.onActivity {
                    state.value =
                        state.value.copy(
                            quality = TrackingQuality.Good,
                            hasPlane = true,
                            reticleHit = sampleHit,
                            flowState = ArFlowState.Ready(sampleHit),
                        )
                }
                harness.assertText("Tap to place a point")
                harness.assertDescContains("Augmented reality viewfinder ready")
                harness.assertControlEnabled(By.text("Place point"), expectedEnabled = true, label = "Place point")
            }
    }

    @Test
    fun ar_distancePolygonWorkflow_placeRemoveUndoCloseSaveClearAndUnits() {
        // Deterministic 3 m x 4 m right triangle on a horizontal plane:
        // seg1 = 3.0 m, seg2 = 4.0 m, total = 7.0 m, closed area = 6.0 m², perimeter = 12.0 m.
        val plannedHits =
            listOf(
                HitCandidate(HitKind.Plane, Vec3(0.0, 0.0, 0.0), distanceM = 1.5, normalDotUp = 1.0),
                HitCandidate(HitKind.Plane, Vec3(3.0, 0.0, 0.0), distanceM = 1.5, normalDotUp = 1.0),
                HitCandidate(HitKind.Plane, Vec3(3.0, 0.0, 4.0), distanceM = 1.5, normalDotUp = 1.0),
            )
        var nextHitIdx = 0
        var nextAnchorId = 1L
        val savedRecords = mutableListOf<SavedMeasurement>()

        val state =
            mutableStateOf(
                ArMeasureUiState(
                    quality = TrackingQuality.Good,
                    hasPlane = true,
                    cameraPermissionGranted = true,
                    reticleHit = plannedHits[0],
                    flowState = ArFlowState.Ready(plannedHits[0]),
                    unitSystem = UnitSystem.Metric,
                    useFractionalInches = true,
                ),
            )
        val screenPoints =
            mutableStateOf(
                listOf(Offset(220f, 520f), Offset(540f, 520f), Offset(540f, 760f)),
            )

        val actions =
            object : ArMeasureActions {
                override fun placeAtReticle() {
                    val hit = plannedHits[nextHitIdx % plannedHits.size]
                    nextHitIdx++
                    val anchor = Anchor(nextAnchorId++, hit.position.x, hit.position.y, hit.position.z, onPlane = true)
                    val nextHit = plannedHits[nextHitIdx % plannedHits.size]
                    state.value =
                        state.value
                            .copy(
                                anchors = state.value.anchors + anchor,
                                reticleHit = nextHit,
                                flowState = ArFlowState.Ready(nextHit),
                            ).recomputedImpl()
                }

                override fun removeAnchor(id: Long) {
                    state.value =
                        state.value
                            .copy(
                                anchors = state.value.anchors.filterNot { it.id == id },
                                polygonClosed = false,
                            ).recomputedImpl()
                }

                override fun undoAnchor() {
                    state.value =
                        state.value
                            .copy(
                                anchors = state.value.anchors.dropLast(1),
                                polygonClosed = false,
                            ).recomputedImpl()
                }

                override fun clearAnchors() {
                    state.value =
                        state.value.copy(
                            anchors = emptyList(),
                            distanceM = null,
                            totalDistanceM = null,
                            areaM2 = null,
                            areaTrustworthy = true,
                            perimeterM = null,
                            polygonClosed = false,
                        )
                }

                override fun closePolygon() {
                    if (state.value.anchors.size < 3) return
                    state.value = state.value.copy(polygonClosed = true).recomputedImpl()
                }

                override fun saveCurrentMeasurement(label: String) {
                    val s = state.value
                    val (kind, value) =
                        when {
                            s.polygonClosed && s.areaM2 != null -> MeasurementKind.Area to s.areaM2
                            s.distanceM != null -> MeasurementKind.Distance to s.distanceM
                            else -> return
                        }
                    savedRecords +=
                        SavedMeasurement(
                            id = (savedRecords.size + 1).toLong(),
                            label = label.ifBlank { "Measurement" },
                            kind = kind,
                            value = value,
                            recordedAtEpochMs = MeasureE2eHarness.FIXED_EPOCH_MS,
                        )
                }
            }

        harness
            .composeInActivity {
                ArMeasureContent(
                    state = state.value,
                    actions = actions,
                    screenPoints = screenPoints.value.take(state.value.anchors.size),
                )
            }.use { scenario ->
                // Initial Ready state: Place point enabled; Undo/Close shape/Save/Clear disabled.
                harness.assertControlEnabled(By.text("Place point"), expectedEnabled = true, label = "Place point")
                harness.assertControlEnabled(
                    By.desc(MeasureE2eHarness.DESC_UNDO),
                    expectedEnabled = false,
                    label = "Undo",
                )
                harness.assertControlEnabled(By.text("Close shape"), expectedEnabled = false, label = "Close shape")
                harness.assertControlEnabled(By.text("Save"), expectedEnabled = false, label = "Save")
                harness.assertControlEnabled(By.text("Clear"), expectedEnabled = false, label = "Clear")

                // Point 1 via "Place point" button.
                harness.clickText("Place point")
                harness.assertDesc("Remove point 1")
                harness.assertControlEnabled(
                    By.desc(MeasureE2eHarness.DESC_UNDO),
                    expectedEnabled = true,
                    label = "Undo",
                )
                harness.assertControlEnabled(By.text("Clear"), expectedEnabled = true, label = "Clear")
                harness.assertControlEnabled(By.text("Save"), expectedEnabled = false, label = "Save")

                // Point 2 via tapping the center of ArOverlay reticle canvas.
                val overlay = harness.assertDescContains("Augmented reality viewfinder ready, 1 point placed")
                val ob = overlay.visibleBounds
                harness.device.click(ob.centerX(), ob.centerY())
                harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)
                harness.assertDesc("Remove point 2")
                harness.assertText(Units.formatLength(3.0, UnitSystem.Metric))
                harness.assertControlEnabled(By.text("Save"), expectedEnabled = true, label = "Save")
                harness.assertControlEnabled(By.text("Close shape"), expectedEnabled = false, label = "Close shape")

                // Point 3 -> polyline readout (last segment 4.000 m + Total 7.000 m) and Close shape enabled.
                harness.clickText("Place point")
                harness.assertDesc("Remove point 3")
                harness.assertText(Units.formatLength(4.0, UnitSystem.Metric))
                harness.assertText("Total ${Units.formatLength(7.0, UnitSystem.Metric)}")
                harness.assertControlEnabled(By.text("Close shape"), expectedEnabled = true, label = "Close shape")

                // Close shape -> Area 6.00 m² and Perimeter 12.00 m; Close shape disables once closed.
                harness.clickText("Close shape")
                harness.assertText("Area ${Units.formatArea(6.0, UnitSystem.Metric)}")
                harness.assertText("Perimeter ${Units.formatLength(12.0, UnitSystem.Metric)}")
                harness.assertControlEnabled(By.text("Close shape"), expectedEnabled = false, label = "Close shape")

                // Unit conversion on live AR readout: Imperial fractional -> Imperial decimal -> Metric.
                scenario.onActivity {
                    state.value = state.value.copy(unitSystem = UnitSystem.Imperial, useFractionalInches = true)
                }
                harness.assertText("Area ${Units.formatArea(6.0, UnitSystem.Imperial)}")
                harness.assertText(
                    "Perimeter ${Units.formatLength(12.0, UnitSystem.Imperial, fractionalInches = true)}",
                )

                scenario.onActivity {
                    state.value = state.value.copy(unitSystem = UnitSystem.Imperial, useFractionalInches = false)
                }
                harness.assertText(
                    "Perimeter ${Units.formatLength(12.0, UnitSystem.Imperial, fractionalInches = false)}",
                )

                scenario.onActivity {
                    state.value = state.value.copy(unitSystem = UnitSystem.Metric)
                }

                // Save closed polygon -> "Saved" snackbar appears and Area measurement is recorded.
                harness.clickText("Save")
                harness.assertText("Saved")
                assertEquals(1, savedRecords.size)
                assertEquals(MeasurementKind.Area, savedRecords.first().kind)
                assertEquals(6.0, savedRecords.first().value, 0.001)

                // Remove middle anchor via its chip -> polygon reopens, 2 anchors remain.
                harness.clickDesc("Remove point 2")
                assertEquals(2, state.value.anchors.size)
                assertTrue("removing an anchor should reopen closed polygon", !state.value.polygonClosed)

                // Undo removes last anchor -> 1 anchor remains.
                harness.clickDesc(MeasureE2eHarness.DESC_UNDO)
                assertEquals(1, state.value.anchors.size)

                // Clear removes remaining anchor -> controls disable again.
                harness.clickText("Clear")
                assertEquals(0, state.value.anchors.size)
                harness.assertControlEnabled(
                    By.desc(MeasureE2eHarness.DESC_UNDO),
                    expectedEnabled = false,
                    label = "Undo",
                )
                harness.assertControlEnabled(By.text("Clear"), expectedEnabled = false, label = "Clear")
                harness.assertControlEnabled(By.text("Save"), expectedEnabled = false, label = "Save")
            }
    }

    @Test
    fun ar_nonPlanarClosedPolygon_showsAreaUnreliableWarning() {
        val anchors =
            listOf(
                Anchor(1L, 0.0, 0.0, 0.0),
                Anchor(2L, 2.0, 0.0, 0.0),
                Anchor(3L, 2.0, 2.0, 2.0),
                Anchor(4L, 0.0, 0.0, 2.0),
            )
        val state =
            ArMeasureUiState(
                quality = TrackingQuality.Good,
                anchors = anchors,
                distanceM = 2.0,
                totalDistanceM = 7.656,
                areaM2 = null,
                areaTrustworthy = false,
                perimeterM = 10.0,
                polygonClosed = true,
                hasPlane = true,
                cameraPermissionGranted = true,
                flowState = ArFlowState.Searching,
            )

        harness
            .composeInActivity {
                ArMeasureContent(state = state, actions = ArMeasureActions.Noop)
            }.use {
                harness.assertText("Not flat — area unavailable")
                harness.assertText("Perimeter ${Units.formatLength(10.0, UnitSystem.Metric)}")
            }
    }

    @Test
    fun ar_xrSessionActive_rendersWithoutCameraPermission() {
        val xrHit = HitCandidate(HitKind.Plane, Vec3(0.0, 1.0, -2.0), distanceM = 2.0, normalDotUp = 1.0)
        val state =
            ArMeasureUiState(
                quality = TrackingQuality.Good,
                hasPlane = true,
                cameraPermissionGranted = false,
                xrSessionActive = true,
                reticleHit = xrHit,
                flowState = ArFlowState.Ready(xrHit),
            )

        harness
            .composeInActivity {
                ArMeasureContent(state = state, actions = ArMeasureActions.Noop)
            }.use {
                harness.assertNoText("AR measure unavailable")
                harness.assertText("Tap to place a point")
                harness.assertControlEnabled(By.text("Place point"), expectedEnabled = true, label = "Place point")
            }
    }
}
