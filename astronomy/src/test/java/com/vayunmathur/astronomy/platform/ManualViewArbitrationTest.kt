package com.vayunmathur.astronomy.platform

import com.vayunmathur.library.sensor.DeviceOrientation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Manual-view arbitration: exploring by pan (beyond the touch slop) hands
 * the view to the user — zoom alone never does — and only a large phone
 * rotation (>= 45 degrees from the orientation at takeover) hands it back
 * to the sensors. Small rotations must not.
 */
class ManualViewArbitrationTest {
    private fun orientation(
        pointingAzDeg: Double = 90.0,
        pointingAltDeg: Double = 30.0,
        viewRotationDeg: Double = 0.0,
    ) = DeviceOrientation(
        azimuthTrueDeg = pointingAzDeg,
        azimuthMagDeg = pointingAzDeg,
        pitchDeg = 0.0,
        rollDeg = 0.0,
        accuracy = 3,
        pointingAzTrueDeg = pointingAzDeg,
        pointingAltDeg = pointingAltDeg,
        viewRotationDeg = viewRotationDeg,
    )

    @Test
    fun `identical orientations have zero rotation and stay manual`() {
        val anchor = orientation()
        assertEquals(0.0, orientationRotationDeg(anchor, anchor), 1e-9)
        assertFalse(shouldReengageTracking(anchor, anchor))
    }

    @Test
    fun `small pointing rotations stay manual`() {
        val anchor = orientation()
        assertFalse(shouldReengageTracking(anchor, orientation(pointingAzDeg = 90.0 + 44.0)))
        assertFalse(shouldReengageTracking(anchor, orientation(pointingAltDeg = 30.0 - 44.0)))
        assertEquals(44.0, orientationRotationDeg(anchor, orientation(pointingAzDeg = 134.0)), 0.01)
    }

    @Test
    fun `pointing rotation at and past 45 degrees reengages tracking`() {
        val anchor = orientation()
        assertTrue(shouldReengageTracking(anchor, orientation(pointingAzDeg = 90.0 + 45.0)))
        assertTrue(shouldReengageTracking(anchor, orientation(pointingAzDeg = 90.0 + 90.0)))
        assertTrue(shouldReengageTracking(anchor, orientation(pointingAltDeg = 30.0 + 50.0)))
    }

    @Test
    fun `azimuth wrap-around measures the short way round`() {
        val anchor = orientation(pointingAzDeg = 350.0, pointingAltDeg = 0.0)
        // 350 -> 40 is a 50-degree rotation, not 310.
        assertEquals(
            50.0,
            orientationRotationDeg(anchor, orientation(pointingAzDeg = 40.0, pointingAltDeg = 0.0)),
            0.01,
        )
        assertTrue(shouldReengageTracking(anchor, orientation(pointingAzDeg = 40.0, pointingAltDeg = 0.0)))
        // 350 -> 20 is only 30 degrees.
        assertFalse(shouldReengageTracking(anchor, orientation(pointingAzDeg = 20.0, pointingAltDeg = 0.0)))
    }

    @Test
    fun `pure roll about the pointing axis counts toward the rotation`() {
        val anchor = orientation()
        assertEquals(50.0, orientationRotationDeg(anchor, orientation(viewRotationDeg = 50.0)), 0.01)
        assertTrue(shouldReengageTracking(anchor, orientation(viewRotationDeg = 50.0)))
        assertFalse(shouldReengageTracking(anchor, orientation(viewRotationDeg = 30.0)))
    }

    @Test
    fun `combined small rotations stay manual until the total reaches 45`() {
        val anchor = orientation()
        // 20 degrees of yaw plus 20 degrees of roll compose to under 45.
        assertFalse(
            shouldReengageTracking(anchor, orientation(pointingAzDeg = 110.0, viewRotationDeg = 20.0)),
        )
        // 30 degrees of yaw plus 30 degrees of roll already compose past 45:
        // the total rotation is the one frame angle, not either axis alone.
        assertTrue(
            shouldReengageTracking(anchor, orientation(pointingAzDeg = 120.0, viewRotationDeg = 30.0)),
        )
    }

    @Test
    fun `no current orientation never reengages`() {
        assertFalse(shouldReengageTracking(orientation(), null))
        assertFalse(shouldReengageTracking(null, null))
    }

    @Test
    fun `missing anchor reengages on the first arriving sample`() {
        // Manual control taken while sensors delivered nothing: no anchor
        // exists to measure 45 degrees from, so the first recovered sample
        // hands the view back to tracking rather than locking Manual forever.
        assertTrue(shouldReengageTracking(null, orientation()))
    }
}
