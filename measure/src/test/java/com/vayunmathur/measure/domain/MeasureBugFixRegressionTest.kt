package com.vayunmathur.measure.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MeasureBugFixRegressionTest {

    @Test
    fun `bearingDelta always stays in half-open minus180 to 180 for large negative deltas`() {
        val d = Units.bearingDelta(0.0, -600.0)
        assertTrue(d >= -180.0 && d < 180.0, "got $d")
        assertEquals(120.0, d, 1e-9)
        assertEquals(-180.0, Units.bearingDelta(0.0, 180.0), 1e-9)
        assertEquals(-180.0, Units.bearingDelta(0.0, -540.0), 1e-9)
    }

    @Test
    fun `Units formatters handle NaN and tiny negative zero safely`() {
        assertEquals("000°", Units.formatBearing(Double.NaN))
        assertEquals("0\"", Units.formatFractionalInches(Double.NaN))
        assertEquals("0\"", Units.formatFractionalInches(-0.01))
    }

    @Test
    fun `LevelMath fromGravity handles NaN without crashing`() {
        val r = LevelMath.fromGravity(Double.NaN, 0.0, 9.8)
        assertEquals(0.0, r.pitchDeg)
        assertEquals(0.0, r.rollDeg)
        assertEquals(0.0, r.edgeAngleDeg)
    }
}
