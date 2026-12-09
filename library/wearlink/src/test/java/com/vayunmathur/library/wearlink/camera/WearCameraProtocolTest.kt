package com.vayunmathur.library.wearlink.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class WearCameraProtocolTest {
    @Test
    fun clampWearZoomHandlesNormalInvertedAndNonFiniteBounds() {
        val normal = WearCameraState(zoomRatio = 1.5f, zoomMin = 0.5f, zoomMax = 8f)
        assertEquals(0.5f, clampWearZoom(0.1f, normal))
        assertEquals(8f, clampWearZoom(20f, normal))
        assertEquals(2.5f, clampWearZoom(2.5f, normal))
        assertEquals(1.5f, clampWearZoom(Float.NaN, normal))
        assertEquals(1.5f, clampWearZoom(Float.POSITIVE_INFINITY, normal))

        val inverted = WearCameraState(zoomRatio = 2f, zoomMin = 6f, zoomMax = 1f)
        assertEquals(1f, clampWearZoom(0.5f, inverted))
        assertEquals(6f, clampWearZoom(9f, inverted))
        assertEquals(3f, clampWearZoom(3f, inverted))

        val nanMin = WearCameraState(zoomRatio = 2f, zoomMin = Float.NaN, zoomMax = 5f)
        assertEquals(2f, clampWearZoom(3f, nanMin))

        val infMax = WearCameraState(zoomRatio = 2f, zoomMin = 1f, zoomMax = Float.POSITIVE_INFINITY)
        assertEquals(2f, clampWearZoom(3f, infMax))

        val allNonFinite =
            WearCameraState(
                zoomRatio = Float.NaN,
                zoomMin = Float.NEGATIVE_INFINITY,
                zoomMax = Float.POSITIVE_INFINITY,
            )
        assertEquals(1f, clampWearZoom(Float.NaN, allNonFinite))
    }
}
