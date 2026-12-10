package com.vayunmathur.library.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Globe twist/tilt: the two-finger twist drives [CameraPosition.bearing] and the
 * two-finger vertical drag drives [CameraPosition.pitch] on an active globe,
 * exactly as on the flat map, and the globe [Projection] honours both so Compose
 * overlays stay glued to the sphere the renderer draws.
 */
class CameraGlobeGestureTest {

    private fun globeCamera(
        zoom: Double = 2.0,
        bearing: Double = 0.0,
        pitch: Double = 0.0,
    ): CameraState {
        val c = CameraState(CameraPosition(GeoPoint(0.0, 0.0), zoom, bearing, pitch))
        c.globeEnabled = true
        c.setViewport(Size(400f, 800f))
        return c
    }

    @Test
    fun globe_twist_turns_the_bearing() {
        val c = globeCamera()
        c.onGesture(
            centroidDp = Offset.Zero,
            panDp = Offset.Zero,
            zoomChange = 1f,
            rotationDeg = -20f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = true,
            zoomEnabled = true,
        )
        assertEquals(20.0, c.position.bearing, 1e-6)
    }

    @Test
    fun globe_bearing_wraps_past_north() {
        val c = globeCamera()
        c.onRotate(350.0)
        c.onRotate(20.0)
        assertEquals(10.0, c.position.bearing, 1e-9)
    }

    @Test
    fun globe_tilt_raises_and_clamps_pitch() {
        val c = globeCamera()
        // Dragging up (negative dy) tilts into the view: 100 Dp up is 40 degrees.
        c.onTilt(-100f)
        assertEquals(40.0, c.position.pitch, 1e-9)
        c.onTilt(-10000f)
        assertEquals(MAX_PITCH, c.position.pitch, 1e-9)
        c.onTilt(10000f)
        assertEquals(0.0, c.position.pitch, 1e-9)
    }

    @Test
    fun globe_pan_and_zoom_preserve_bearing_and_pitch() {
        val c = globeCamera()
        c.onRotate(45.0)
        c.onTilt(-50f)
        c.onGesture(
            centroidDp = Offset(200f, 400f),
            panDp = Offset(30f, -10f),
            zoomChange = 1f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = true,
            zoomEnabled = true,
        )
        assertEquals(45.0, c.position.bearing, 1e-9, "globe pan must not reset the bearing")
        assertEquals(20.0, c.position.pitch, 1e-9, "globe pan must not reset the pitch")
        c.onGesture(
            centroidDp = Offset(200f, 400f),
            panDp = Offset.Zero,
            zoomChange = 2f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = true,
            zoomEnabled = true,
        )
        assertEquals(45.0, c.position.bearing, 1e-9, "globe zoom must not reset the bearing")
        assertEquals(20.0, c.position.pitch, 1e-9, "globe zoom must not reset the pitch")
    }

    @Test
    fun globe_rotate_gate_suppresses_only_rotation() {
        val c = globeCamera()
        c.onGesture(
            centroidDp = Offset(200f, 400f),
            panDp = Offset(20f, 0f),
            zoomChange = 1f,
            rotationDeg = -30f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = true,
            zoomEnabled = true,
            rotateEnabled = false,
        )
        assertEquals(0.0, c.position.bearing, 1e-9)
        assertTrue(
            c.position.target.longitude != 0.0 || c.position.target.latitude != 0.0,
            "the globe pan must still apply while rotation is gated",
        )
    }

    @Test
    fun globe_bearing_rotates_the_projection() {
        // Bearing 90: east points up the screen, north points left.
        val c = globeCamera(bearing = 90.0)
        val proj = assertNotNull(c.projection)
        val east = proj.screenLocationFromPosition(GeoPoint(20.0, 0.0))
        assertTrue(east.y.value < 400f, "east should be above centre at bearing 90, was $east")
        val north = proj.screenLocationFromPosition(GeoPoint(0.0, 20.0))
        assertTrue(north.x.value < 200f, "north should be left of centre at bearing 90, was $north")
    }

    @Test
    fun globe_pitch_tips_the_sphere() {
        val level = assertNotNull(globeCamera().projection)
        val levelNorth = level.screenLocationFromPosition(GeoPoint(0.0, 40.0))
        val tipped = assertNotNull(globeCamera(pitch = 30.0).projection)
        val tippedCentre = tipped.screenLocationFromPosition(GeoPoint(0.0, 0.0))
        val tippedNorth = tipped.screenLocationFromPosition(GeoPoint(0.0, 40.0))
        assertTrue(
            tippedCentre.y.value > 400f,
            "the target should slip down-screen as the sphere tips, was $tippedCentre",
        )
        assertTrue(
            abs(tippedNorth.y.value - 400f) < abs(levelNorth.y.value - 400f),
            "a northern point should move toward the centre under pitch: $levelNorth -> $tippedNorth",
        )
    }

    @Test
    fun globe_projection_round_trips_under_bearing_and_pitch() {
        val c = globeCamera(bearing = 35.0, pitch = 25.0)
        val proj = assertNotNull(c.projection)
        val geo = GeoPoint(15.0, 25.0)
        val round = proj.positionFromScreenLocation(proj.screenLocationFromPosition(geo))
        assertEquals(geo.longitude, round.longitude, 1e-6)
        assertEquals(geo.latitude, round.latitude, 1e-6)
        // And the inverse direction: a screen point survives geo and back.
        val screen = DpOffset(260.dp, 300.dp)
        val back = proj.screenLocationFromPosition(proj.positionFromScreenLocation(screen))
        assertEquals(screen.x.value, back.x.value, 0.01f)
        assertEquals(screen.y.value, back.y.value, 0.01f)
    }

    @Test
    fun globe_view_rotate_identity_and_inverse() {
        val p = globeViewRotate(0.3, -0.4, 0.8, 0.0, 0.0)
        assertEquals(0.3, p.first, 1e-12)
        assertEquals(-0.4, p.second, 1e-12)
        assertEquals(0.8, p.third, 1e-12)
        val rotated = globeViewRotate(0.3, -0.4, 0.8, 47.0, 31.0)
        val back = globeViewUnrotate(rotated.first, rotated.second, rotated.third, 47.0, 31.0)
        assertEquals(0.3, back.first, 1e-9)
        assertEquals(-0.4, back.second, 1e-9)
        assertEquals(0.8, back.third, 1e-9)
        // Rotation preserves the unit length.
        val len = rotated.first * rotated.first + rotated.second * rotated.second +
            rotated.third * rotated.third
        assertEquals(0.3 * 0.3 + 0.4 * 0.4 + 0.8 * 0.8, len, 1e-9)
    }

    @Test
    fun bearing_and_pitch_survive_the_flat_threshold_crossing() {
        val c = globeCamera()
        c.onRotate(30.0)
        c.onTilt(-50f)
        // Zoom in past GLOBE_DETAIL_ZOOM: the flat path takes over with the
        // same bearing/pitch, no re-clamp jump.
        c.onGesture(
            centroidDp = Offset(200f, 400f),
            panDp = Offset.Zero,
            zoomChange = 64f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = true,
            zoomEnabled = true,
        )
        assertTrue(c.position.zoom >= GLOBE_DETAIL_ZOOM, "zoom was ${c.position.zoom}")
        assertEquals(30.0, c.position.bearing, 1e-9)
        assertEquals(20.0, c.position.pitch, 1e-9)
    }

    @Test
    fun globe_anchored_zoom_under_bearing_keeps_anchor_fixed() {
        // Bearing 90: east is up, north is left. Zooming about a point above centre (east)
        // must move the camera east (positive longitude), not north.
        val c = globeCamera(zoom = 2.0, bearing = 90.0)
        val anchor = Offset(200f, 250f)
        val projBefore = assertNotNull(c.projection)
        val geoBefore = projBefore.positionFromScreenLocation(DpOffset(anchor.x.dp, anchor.y.dp))
        c.onGesture(
            centroidDp = anchor,
            panDp = Offset.Zero,
            zoomChange = 2f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = false,
            zoomEnabled = true,
            rotateEnabled = false,
        )
        assertTrue(c.position.target.longitude > 0.0, "zooming toward screen-up at bearing 90 moves east: ${c.position.target}")
        val projAfter = assertNotNull(c.projection)
        val screenAfter = projAfter.screenLocationFromPosition(geoBefore)
        assertTrue(
            abs(screenAfter.x.value - anchor.x) < 15f && abs(screenAfter.y.value - anchor.y) < 15f,
            "anchored geo should stay near $anchor, landed at $screenAfter",
        )
    }
}
