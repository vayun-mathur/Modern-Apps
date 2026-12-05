package com.vayunmathur.astronomy.domain.projection

import androidx.compose.ui.geometry.Offset
import com.vayunmathur.astronomy.domain.engine.AltAz
import com.vayunmathur.astronomy.domain.engine.toRad
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pinch-zoom / pan math over [ViewState]: zooming about the pinch centroid
 * keeps the sky point under the fingers fixed, the FOV clamps to the shared
 * limits, pan moves less sky at a narrower FOV, and nearby objects separate
 * enough at high zoom for tap picking to tell them apart.
 */
class ViewTransformTest {
    private val base = ViewState(30.0.toRad(), 40.0.toRad(), 70f, 1080f, 1920f)

    @Test
    fun zoom_about_centroid_keeps_centroid_sky_point_fixed() {
        val centroid = Offset(800f, 600f)
        val skyAtCentroid = StereographicProjection(base).unproject(centroid)
        assertNotNull(skyAtCentroid)

        val zoomed = base.zoomedAbout(centroid, zoomFactor = 2f)

        assertEquals(35f, zoomed.fovDeg, 0.01f)
        val reprojected = StereographicProjection(zoomed).project(skyAtCentroid)
        assertNotNull(reprojected)
        assertTrue(abs(reprojected.x - centroid.x) < 1f, "x drifted: ${reprojected.x} vs ${centroid.x}")
        assertTrue(abs(reprojected.y - centroid.y) < 1f, "y drifted: ${reprojected.y} vs ${centroid.y}")
    }

    @Test
    fun zoom_about_screen_center_keeps_view_center_fixed() {
        val center = Offset(base.screenW / 2, base.screenH / 2)
        val zoomed = base.zoomedAbout(center, zoomFactor = 2f)
        assertEquals(base.centerAzRad, zoomed.centerAzRad, 1e-9)
        assertEquals(base.centerAltRad, zoomed.centerAltRad, 1e-9)
        assertEquals(35f, zoomed.fovDeg, 0.01f)
    }

    @Test
    fun zoom_out_about_centroid_keeps_centroid_sky_point_fixed() {
        val centroid = Offset(250f, 1400f)
        val skyAtCentroid = StereographicProjection(base).unproject(centroid)
        assertNotNull(skyAtCentroid)

        val zoomed = base.zoomedAbout(centroid, zoomFactor = 0.5f)

        assertEquals(120f, zoomed.fovDeg, 0.01f)
        val reprojected = StereographicProjection(zoomed).project(skyAtCentroid)
        assertNotNull(reprojected)
        assertTrue(abs(reprojected.x - centroid.x) < 1f, "x drifted: ${reprojected.x} vs ${centroid.x}")
        assertTrue(abs(reprojected.y - centroid.y) < 1f, "y drifted: ${reprojected.y} vs ${centroid.y}")
    }

    @Test
    fun zoom_clamps_to_shared_fov_limits() {
        val centroid = Offset(800f, 600f)
        assertEquals(ViewState.MAX_FOV_DEG, base.zoomedAbout(centroid, 0.01f).fovDeg)
        assertEquals(ViewState.MIN_FOV_DEG, base.zoomedAbout(centroid, 100f).fovDeg)
        // Already at a limit: zooming further that way changes nothing at all.
        val atMin = base.copy(fovDeg = ViewState.MIN_FOV_DEG)
        assertEquals(atMin, atMin.zoomedAbout(centroid, 4f))
        val atMax = base.copy(fovDeg = ViewState.MAX_FOV_DEG)
        assertEquals(atMax, atMax.zoomedAbout(centroid, 0.25f))
    }

    @Test
    fun pan_moves_center_sky_point_by_the_drag_amount() {
        val drag = Offset(120f, -80f)
        val centerSky = AltAz(base.centerAzRad, base.centerAltRad)

        val panned = base.pannedBy(drag)

        // Content follows the finger: the old center lands a drag away from
        // the new center (approximately — the projection is not affine, so a
        // few pixels of drift across a 144-pixel drag is expected) ...
        val reprojected = StereographicProjection(panned).project(centerSky)
        assertNotNull(reprojected)
        assertTrue(abs(reprojected.x - (base.screenW / 2 + drag.x)) < 16f, "x: ${reprojected.x}")
        assertTrue(abs(reprojected.y - (base.screenH / 2 + drag.y)) < 16f, "y: ${reprojected.y}")
        // ... and exactly for the point the pan is defined by: the sky that
        // sat at center-minus-drag now sits at the center.
        val anchorSky =
            StereographicProjection(base).unproject(Offset(base.screenW / 2 - drag.x, base.screenH / 2 - drag.y))
        assertNotNull(anchorSky)
        val anchorLanded = StereographicProjection(panned).project(anchorSky)
        assertNotNull(anchorLanded)
        assertTrue(abs(anchorLanded.x - base.screenW / 2) < 1f, "anchor x: ${anchorLanded.x}")
        assertTrue(abs(anchorLanded.y - base.screenH / 2) < 1f, "anchor y: ${anchorLanded.y}")
    }

    @Test
    fun pan_at_narrow_fov_moves_proportionally_less_sky() {
        val drag = Offset(200f, 0f)
        val widePan = base.pannedBy(drag)
        val narrowPan = base.copy(fovDeg = 15f).pannedBy(drag)

        val wideShift = abs(widePan.centerAzRad - base.centerAzRad)
        val narrowShift = abs(narrowPan.centerAzRad - base.centerAzRad)
        assertTrue(
            narrowShift < wideShift / 2,
            "narrow shift $narrowShift should be far below wide $wideShift",
        )
    }

    @Test
    fun pan_gate_withholds_centroid_drift_below_the_slop() {
        val gate = GesturePanGate(slopPx = 24f)
        gate.beginGesture()
        // Pinch centroid drift: several small deltas that never add up to a pan.
        assertEquals(Offset.Zero, gate.consumePan(Offset(10f, 0f)))
        assertEquals(Offset.Zero, gate.consumePan(Offset(0f, 10f)))
        assertFalse(gate.isPanActive)
    }

    @Test
    fun pan_gate_releases_the_accumulated_pan_once_the_slop_is_crossed() {
        val gate = GesturePanGate(slopPx = 24f)
        gate.beginGesture()
        assertEquals(Offset.Zero, gate.consumePan(Offset(20f, 0f)))
        // Crossing event releases everything withheld so far, not just this delta.
        assertEquals(Offset(30f, 0f), gate.consumePan(Offset(10f, 0f)))
        assertTrue(gate.isPanActive)
        // Once open, each delta passes straight through.
        assertEquals(Offset(5f, -3f), gate.consumePan(Offset(5f, -3f)))
        assertEquals(Offset.Zero, gate.consumePan(Offset.Zero))
    }

    @Test
    fun pan_gate_resets_between_gestures() {
        val gate = GesturePanGate(slopPx = 24f)
        gate.beginGesture()
        gate.consumePan(Offset(30f, 0f))
        assertTrue(gate.isPanActive)
        gate.beginGesture()
        assertFalse(gate.isPanActive)
        assertEquals(Offset.Zero, gate.consumePan(Offset(10f, 0f)))
    }

    @Test
    fun nearby_objects_separate_and_pick_correctly_at_high_zoom() {
        // Two stars two degrees apart in azimuth, east of the view center.
        val starA = AltAz(base.centerAzRad + 4.0.toRad(), base.centerAltRad)
        val starB = AltAz(base.centerAzRad + 6.0.toRad(), base.centerAltRad)
        val centroid = StereographicProjection(base).project(starA)
        assertNotNull(centroid)

        val zoomed = base.zoomedAbout(centroid, zoomFactor = 4f)
        val proj = StereographicProjection(zoomed)
        val posA = proj.project(starA)
        val posB = proj.project(starB)
        assertNotNull(posA)
        assertNotNull(posB)
        // The centroid star stays under the fingers after zooming in.
        assertTrue(
            abs(posA.x - centroid.x) < 1f && abs(posA.y - centroid.y) < 1f,
            "centroid star moved: $posA vs $centroid",
        )
        // At the zoomed FOV the pair is far enough apart that the nearest-hit
        // rule used for taps picks the tapped star, not its neighbour.
        assertTrue(
            hypot(posA.x - posB.x, posA.y - posB.y) > 72f,
            "stars still overlap for picking",
        )
        val tapNearB = Offset(posB.x + 10f, posB.y)
        val nearest =
            listOf(starA to posA, starB to posB).minBy { (_, off) ->
                hypot(off.x - tapNearB.x, off.y - tapNearB.y)
            }
        assertEquals(starB, nearest.first)
    }
}
