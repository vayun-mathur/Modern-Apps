package com.vayunmathur.astronomy.domain.engine

import com.vayunmathur.astronomy.data.model.OrbitalElements
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AstronomyBugFixRegressionTest {
    @Test
    fun `RiseSetCalculator handles geographic poles without NaN or division by zero`() {
        val jd0 = TimeEngine.J2000
        // North pole, star at +45 deg dec -> circumpolar.
        val northStar = RiseSetCalculator.starRiseSet(jd0, Math.PI / 2.0, 0.0, RaDec(0.0, Math.PI / 4.0))
        assertTrue(northStar.isCircumpolar)
        assertFalse(northStar.isNeverUp)

        // North pole, star at -45 deg dec -> never up.
        val southStar = RiseSetCalculator.starRiseSet(jd0, Math.PI / 2.0, 0.0, RaDec(0.0, -Math.PI / 4.0))
        assertTrue(southStar.isNeverUp)
        assertFalse(southStar.isCircumpolar)

        // Star exactly at north celestial pole from equator -> circumpolar or never-up cleanly, no NaN.
        val poleStar = RiseSetCalculator.starRiseSet(jd0, 0.0, 0.0, RaDec(0.0, Math.PI / 2.0))
        assertTrue(poleStar.isCircumpolar || poleStar.isNeverUp)
    }

    @Test
    fun `PlanetaryCalculator survives degenerate eccentricity without NaN`() {
        val degenerate =
            OrbitalElements(
                id = "TEST",
                name = "Test",
                a = 1.0,
                e = 1.0,
                iDeg = 0.0,
                omegaDeg = 0.0,
                wDeg = 0.0,
                lDeg = 0.0,
                m0Deg = 0.0,
                nDegPerDay = 1.0,
                magBase = 0.0,
            )
        val (x, y, z) = PlanetaryCalculator.heliocentricEcliptic(degenerate, TimeEngine.J2000)
        assertTrue(x.isFinite() && y.isFinite() && z.isFinite())
    }
}
