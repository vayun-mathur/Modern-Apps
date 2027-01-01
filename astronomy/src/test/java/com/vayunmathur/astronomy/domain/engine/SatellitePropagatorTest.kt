package com.vayunmathur.astronomy.domain.engine

import com.vayunmathur.astronomy.data.BuiltInSatellites
import com.vayunmathur.astronomy.data.model.SatelliteEntry
import com.vayunmathur.astronomy.domain.AstronomyNative
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Unit tests for the TLE parser and Rust-backed [SatellitePropagator] JNI bridge. */
class SatellitePropagatorTest {
    private val iss = BuiltInSatellites.satellites.first { it.noradId == 25544 }
    private val goes18 =
        SatelliteEntry(
            noradId = 51850,
            name = "GOES-18",
            category = "geo",
            stdMag = 11.5,
            stationKept = true,
            epochDate = "2026-12-31",
            tleLine1 = "1 51850U 22021A   26365.91701179 -.00000237  00000+0  00000+0 0  9995",
            tleLine2 = "2 51850   0.0831  50.1070 0000682 141.7204 191.1583  1.00272431 17758",
        )

    // Fixed epoch: 2027-01-01 06:00:00 UTC (deterministic fixture, no wall clock)
    private val testJd = 2461406.75
    private val sfLatRad = 37.7749.toRad()
    private val sfLonRad = (-122.4194).toRad()

    @Test
    fun `packElements parses valid TLEs and rejects malformed ones safely`() {
        val packed = SatellitePropagator.packElements(iss)
        assertNotNull(packed)
        assertEquals(10, packed.size)
        assertTrue(packed.all { it.isFinite() })
        assertFalse(SatellitePropagator.isGeostationary(iss))
        assertTrue(SatellitePropagator.isGeostationary(goes18))

        val malformed = iss.copy(tleLine1 = "short", tleLine2 = "bad")
        assertNull(SatellitePropagator.packElements(malformed))
    }

    @Test
    fun `batch propagation computes realistic ISS and GEO altitudes and long-horizon stability`() {
        val states =
            SatellitePropagator.propagateAll(
                entries = listOf(iss, goes18),
                jd = testJd,
                latRad = sfLatRad,
                lonRad = sfLonRad,
            )
        assertEquals(2, states.size)
        val issState = assertNotNull(states[0])
        assertTrue(issState.altitudeKm in 400.0..440.0, "ISS alt=${issState.altitudeKm}")
        assertTrue(issState.speedKmS in 7.55..7.75, "ISS speed=${issState.speedKmS}")
        assertTrue(issState.slantRangeKm >= issState.altitudeKm * 0.9)

        val geoState = assertNotNull(states[1])
        assertTrue(geoState.altitudeKm in 35_400.0..36_200.0, "GEO alt=${geoState.altitudeKm}")

        // +180 days station-kept horizon: finite, realistic ISS altitude, no decay crash
        val farFuture =
            SatellitePropagator
                .propagateAll(listOf(iss), testJd + 180.0, sfLatRad, sfLonRad)
                .firstOrNull()
        assertNotNull(farFuture)
        assertTrue(farFuture.altitudeKm in 400.0..440.0, "ISS +180d alt=${farFuture.altitudeKm}")
        assertTrue(farFuture.altAz.azRad.isFinite() && farFuture.altAz.altRad.isFinite())
    }

    @Test
    fun `sky arc track spans t-5m to t+10m and pass predictor finds ISS passes`() {
        val track = SatellitePropagator.track(iss, testJd, sfLatRad, sfLonRad)
        assertEquals(61, track.size)
        assertTrue(track.first().jd < testJd && track.last().jd > testJd)
        assertTrue(track.all { it.altAz.azRad.isFinite() && it.altAz.altRad.isFinite() })

        if (AstronomyNative.available) {
            val passes = SatellitePropagator.nextPasses(iss, testJd, sfLatRad, sfLonRad)
            assertTrue(passes.isNotEmpty(), "Expected upcoming ISS passes within 7 days")
            passes.forEach { p ->
                assertTrue(p.riseJd < p.maxElJd && p.maxElJd < p.setJd)
                assertTrue(p.maxElDeg in 10.0..90.0)
            }
            assertTrue(SatellitePropagator.nextPasses(goes18, testJd, sfLatRad, sfLonRad).isEmpty())
        }
    }
}
