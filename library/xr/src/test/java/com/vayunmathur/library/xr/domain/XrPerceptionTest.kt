package com.vayunmathur.library.xr.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XrPerceptionTest {

    @Test
    fun noneSnapshotHasNoPlaneAndNoTracking() {
        assertFalse(XrPerceptionSnapshot.None.hasPlane)
        assertFalse(XrPerceptionSnapshot.None.isTracking)
        assertNull(XrPerceptionSnapshot.None.devicePosition)
    }

    @Test
    fun planeNormalDotUpFollowsOrientationClass() {
        fun plane(kind: XrPlaneKind) = XrPlaneSnapshot(
            centre = XrVec3(0.0, 0.0, 0.0),
            kind = kind,
            widthM = 1.0,
            heightM = 1.0,
            isTracking = true,
        )
        assertEquals(1.0, plane(XrPlaneKind.HorizontalUp).normalDotUp)
        assertEquals(1.0, plane(XrPlaneKind.HorizontalDown).normalDotUp)
        assertEquals(0.0, plane(XrPlaneKind.Vertical).normalDotUp)
        assertNull(plane(XrPlaneKind.Unknown).normalDotUp)
    }

    @Test
    fun hasPlaneRequiresATrackingPlane() {
        val untracked = XrPlaneSnapshot(
            centre = XrVec3(0.0, 0.0, 0.0),
            kind = XrPlaneKind.HorizontalUp,
            widthM = 1.0,
            heightM = 1.0,
            isTracking = false,
        )
        assertFalse(XrPerceptionSnapshot(planes = listOf(untracked)).hasPlane)
        assertTrue(
            XrPerceptionSnapshot(planes = listOf(untracked.copy(isTracking = true))).hasPlane,
        )
    }

    @Test
    fun vec3FinitenessRejectsNaNAndInfinity() {
        assertTrue(XrVec3(1.0, 2.0, 3.0).isFinite())
        assertFalse(XrVec3(Double.NaN, 0.0, 0.0).isFinite())
        assertFalse(XrVec3(0.0, Double.POSITIVE_INFINITY, 0.0).isFinite())
    }
}
