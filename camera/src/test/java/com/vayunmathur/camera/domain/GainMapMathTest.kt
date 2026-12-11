package com.vayunmathur.camera.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GainMapMathTest {

    @Test
    fun identicalHdrAndSdrEncodeZeroGain() {
        assertEquals(0, GainMapMath.encodeGainByte(hdr = 0.5f, sdr = 0.5f))
        assertEquals(1f, GainMapMath.decodeRatio(0), 1e-6f)
    }

    @Test
    fun fourTimesBrighterIsFullGainAtDefaultParams() {
        // Default max is 2 stops: log2(4) = 2 -> normalised 1 -> 255.
        assertEquals(255, GainMapMath.encodeGainByte(hdr = 1.0f, sdr = 0.25f))
        assertEquals(4f, GainMapMath.decodeRatio(255), 1e-3f)
    }

    @Test
    fun encodeDecodeRoundTripsWithinQuantisation() {
        for (ratio in listOf(1.0f, 1.5f, 2.0f, 3.0f, 4.0f)) {
            val byte = GainMapMath.encodeGainByte(hdr = ratio * 0.2f, sdr = 0.2f)
            val decoded = GainMapMath.decodeRatio(byte)
            assertTrue(kotlin.math.abs(decoded - ratio) / ratio < 0.03f, "ratio $ratio -> $byte -> $decoded")
        }
    }

    @Test
    fun headroomScalesTheBoost() {
        // Half headroom applies half the stops: 2^(2 * 0.5) = 2x.
        assertEquals(2f, GainMapMath.decodeRatio(255, headroom = 0.5f), 1e-3f)
        assertEquals(1f, GainMapMath.decodeRatio(255, headroom = 0f), 1e-6f)
    }

    @Test
    fun planeEncodeMatchesPerPixelEncode() {
        val hdr = floatArrayOf(0.2f, 0.4f, 0.8f)
        val sdr = floatArrayOf(0.2f, 0.2f, 0.2f)
        val bytes = GainMapMath.encodeGainMap(hdr, sdr)
        assertEquals(3, bytes.size)
        assertEquals(0, bytes[0].toInt() and 0xFF)
        assertEquals(255, bytes[2].toInt() and 0xFF)
    }

    @Test
    fun fromLinearGainMapConvertsRatiosAndHeadroomsToLog2Stops() {
        val params = GainMapMath.fromLinearGainMap(
            ratioMin = floatArrayOf(0.5f, 0.5f, 0.5f),
            ratioMax = floatArrayOf(8f, 8f, 8f),
            gamma = floatArrayOf(1.25f, 1.25f, 1.25f),
            epsilonSdr = floatArrayOf(0.015625f, 0.015625f, 0.015625f),
            epsilonHdr = floatArrayOf(0.015625f, 0.015625f, 0.015625f),
            minDisplayRatioForHdrTransition = 1f,
            displayRatioForFullHdr = 8f,
        )
        assertEquals(-1f, params.min, 1e-5f)
        assertEquals(3f, params.max, 1e-5f)
        assertEquals(1.25f, params.gamma, 1e-5f)
        assertEquals(0.015625f, params.offsetSdr, 1e-5f)
        assertEquals(0.015625f, params.offsetHdr, 1e-5f)
        assertEquals(0f, params.hdrCapacityMin, 1e-5f)
        assertEquals(3f, params.hdrCapacityMax, 1e-5f)
    }

    @Test
    fun fromLinearGainMapFallsBackSafelyOnMalformedValues() {
        val params = GainMapMath.fromLinearGainMap(
            ratioMin = floatArrayOf(Float.NaN, -1f, 0f),
            ratioMax = floatArrayOf(0f, -2f, Float.POSITIVE_INFINITY),
            gamma = floatArrayOf(0f, -1f, Float.NaN),
            epsilonSdr = floatArrayOf(Float.NaN),
            epsilonHdr = floatArrayOf(Float.NEGATIVE_INFINITY),
            minDisplayRatioForHdrTransition = -1f,
            displayRatioForFullHdr = 0f,
        )
        assertEquals(GainMapParams.DEFAULT, params)
    }
}
