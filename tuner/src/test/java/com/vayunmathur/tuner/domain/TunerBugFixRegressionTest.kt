package com.vayunmathur.tuner.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TunerBugFixRegressionTest {
    @Test
    fun `nearestMidi rejects non-positive and NaN frequencies`() {
        val ref = PitchReference(DEFAULT_A4_HZ)
        assertFailsWith<IllegalArgumentException> { ref.nearestMidi(0.0) }
        assertFailsWith<IllegalArgumentException> { ref.nearestMidi(-440.0) }
        assertFailsWith<IllegalArgumentException> { ref.nearestMidi(Double.NaN) }
        assertEquals(69, ref.nearestMidi(440.0))
    }

    @Test
    fun `PhaseSlope refine never returns non-positive or NaN frequency on noisy harmonics`() {
        val fs = 48_000.0
        val ps = PhaseSlope(fs, subWindow = 1024, separation = 1024)
        // Construct a signal with strong high partials shifted upward so an unconstrained
        // linear fit against n^2 would extrapolate a negative y-intercept.
        val buf =
            DoubleArray(ps.requiredSamples) { i ->
                val t = i / fs
                0.05 * kotlin.math.sin(2.0 * kotlin.math.PI * 100.0 * t) +
                    0.2 * kotlin.math.sin(2.0 * kotlin.math.PI * 205.0 * t) +
                    0.5 * kotlin.math.sin(2.0 * kotlin.math.PI * 315.0 * t) +
                    0.9 * kotlin.math.sin(2.0 * kotlin.math.PI * 425.0 * t)
            }
        val res = ps.refine(buf, 0, 100.0)
        if (res != null) {
            assertTrue(res.frequencyHz.isFinite() && res.frequencyHz > 0.0, "got ${res.frequencyHz}")
        }
    }
}
