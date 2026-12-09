package com.vayunmathur.measure.platform

import com.vayunmathur.library.xr.domain.XrHitSnapshot
import com.vayunmathur.library.xr.domain.XrVec3
import com.vayunmathur.measure.domain.HitKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class XrArHitProviderTest {

    @Test
    fun planeHitMapsToPlaneCandidate() {
        val candidate = XrHitSnapshot(
            position = XrVec3(1.0, 0.0, -2.0),
            distanceM = 2.24,
            onPlane = true,
            normalDotUp = 1.0,
        ).toHitCandidate()
        assertEquals(HitKind.Plane, candidate.kind)
        assertEquals(1.0, candidate.position.x)
        assertEquals(-2.0, candidate.position.z)
        assertEquals(2.24, candidate.distanceM)
        assertEquals(0.0, candidate.angularErrorDeg)
        assertEquals(1.0, candidate.normalDotUp)
    }

    @Test
    fun nonPlaneHitMapsToFeaturePoint() {
        val candidate = XrHitSnapshot(
            position = XrVec3(0.0, 1.0, -1.0),
            distanceM = 1.41,
            onPlane = false,
            normalDotUp = null,
        ).toHitCandidate()
        assertEquals(HitKind.FeaturePoint, candidate.kind)
        assertNull(candidate.normalDotUp)
    }

    @Test
    fun noPerceptionSessionYieldsNoHit() {
        val provider = XrArHitProvider { null }
        assertNull(provider.centreHit(0L))
        assertEquals(false, provider.anchor(providerHit()))
    }

    private fun providerHit() = XrHitSnapshot(
        position = XrVec3(0.0, 0.0, -1.0),
        distanceM = 1.0,
        onPlane = true,
        normalDotUp = 1.0,
    ).toHitCandidate()
}
