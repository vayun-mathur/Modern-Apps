package com.vayunmathur.astronomy.domain.engine

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class CoordinateTransformsTest {
    @Test
    fun raDec_to_AltAz_roundTrip() {
        val lat = 37.7749.toRad()
        val lst = 100.0.toRad()
        val original = RaDec(45.0.toRad(), 20.0.toRad())
        val altAz = CoordinateTransforms.raDecToAltAz(original, lst, lat)
        val back = CoordinateTransforms.altAzToRaDec(altAz, lst, lat)
        val dist = CoordinateTransforms.angularDistanceRad(original, back)
        assertTrue(dist < 1e-6, "roundtrip error $dist rad")
    }

    @Test
    fun raDec_to_AltAz_known_zenith() {
        // At lst == ra and dec == lat => zenith alt 90 deg
        val lat = 37.0.toRad()
        val ra = 120.0.toRad()
        val lst = ra
        val rd = RaDec(ra, lat)
        val aa = CoordinateTransforms.raDecToAltAz(rd, lst, lat)
        assertTrue(abs(aa.altRad.toDeg() - 90.0) < 0.001, "expected zenith but ${aa.altDeg}")
    }

    @Test
    fun batchMatchesSingle() {
        val lat = 0.5
        val lst = 1.2
        val list = List(100) { RaDec(it * 0.06, (it % 20 - 10) * 0.05) }
        val batch = CoordinateTransforms.batchRaDecToAltAz(list, lst, lat)
        list.forEachIndexed { i, rd ->
            val single = CoordinateTransforms.raDecToAltAz(rd, lst, lat)
            assertTrue(abs(single.altRad - batch[i].altRad) < 1e-9)
            assertTrue(abs(single.azRad - batch[i].azRad) < 1e-9)
        }
    }

    @Test
    fun raDec_to_AltAz_at_north_pole_uses_continuous_azimuth() {
        // At the geographic pole altitude equals declination and azimuth is
        // the continuous limit HA + 180deg (HA = LST - RA = 55deg here), not
        // whatever the division by cos(lat) ~ 6e-17 happens to amplify.
        val lat = 90.0.toRad()
        val lst = 100.0.toRad()
        val aa = CoordinateTransforms.raDecToAltAz(RaDec(45.0.toRad(), 20.0.toRad()), lst, lat)
        assertTrue(abs(aa.altDeg - 20.0) < 1e-6, "pole alt ${aa.altDeg}")
        assertTrue(abs(aa.azDeg - 235.0) < 1e-6, "pole az ${aa.azDeg}, expected 235")
        val aa2 = CoordinateTransforms.raDecToAltAz(RaDec(200.0.toRad(), (-30.0).toRad()), lst, lat)
        assertTrue(abs(aa2.altDeg - (-30.0)) < 1e-6, "pole alt ${aa2.altDeg}")
        assertTrue(abs(aa2.azDeg - 80.0) < 1e-6, "pole az ${aa2.azDeg}, expected 80")
    }

    @Test
    fun raDec_to_AltAz_at_south_pole_uses_continuous_azimuth() {
        val lat = (-90.0).toRad()
        val lst = 100.0.toRad()
        val aa = CoordinateTransforms.raDecToAltAz(RaDec(45.0.toRad(), 20.0.toRad()), lst, lat)
        assertTrue(abs(aa.altDeg - (-20.0)) < 1e-6, "pole alt ${aa.altDeg}")
        assertTrue(abs(aa.azDeg - 305.0) < 1e-6, "pole az ${aa.azDeg}, expected 305")
    }

    @Test
    fun altAz_roundTrip_at_both_poles() {
        val lst = 100.0.toRad()
        for (latDeg in listOf(90.0, -90.0)) {
            val lat = latDeg.toRad()
            for ((raDeg, decDeg) in listOf(45.0 to 20.0, 200.0 to -30.0, 45.0 to 80.0, 320.0 to -60.0)) {
                val original = RaDec(raDeg.toRad(), decDeg.toRad())
                val altAz = CoordinateTransforms.raDecToAltAz(original, lst, lat)
                val back = CoordinateTransforms.altAzToRaDec(altAz, lst, lat)
                val dist = CoordinateTransforms.angularDistanceRad(original, back)
                assertTrue(dist < 1e-6, "lat $latDeg ra $raDeg dec $decDeg roundtrip error $dist rad")
            }
        }
    }

    @Test
    fun batchMatchesSingleAtPoles() {
        // The batch path is the Rust port of the scalar transform; it must
        // not diverge from it exactly where the old formula broke.
        val lst = 100.0.toRad()
        val list =
            listOf(
                RaDec(45.0.toRad(), 20.0.toRad()),
                RaDec(200.0.toRad(), (-30.0).toRad()),
            )
        for (latDeg in listOf(90.0, -90.0)) {
            val lat = latDeg.toRad()
            val batch = CoordinateTransforms.batchRaDecToAltAz(list, lst, lat)
            list.forEachIndexed { i, rd ->
                val single = CoordinateTransforms.raDecToAltAz(rd, lst, lat)
                assertTrue(abs(single.altRad - batch[i].altRad) < 1e-9, "lat $latDeg alt[$i]")
                assertTrue(abs(single.azRad - batch[i].azRad) < 1e-9, "lat $latDeg az[$i]")
            }
        }
    }

    @Test
    fun ecliptic_roundTrip() {
        val eps = 23.44.toRad()
        val rd = RaDec(60.0.toRad(), 15.0.toRad())
        val ecl = CoordinateTransforms.raDecToEcliptic(rd, eps)
        val back = CoordinateTransforms.eclipticToRaDec(ecl, eps)
        val dist = CoordinateTransforms.angularDistanceRad(rd, back)
        assertTrue(dist < 1e-9, "ecliptic roundtrip $dist")
    }

    @Test
    fun angularDistance_same_zero() {
        val a = RaDec(0.0, 0.0)
        assertTrue(CoordinateTransforms.angularDistanceRad(a, a) < 1e-12)
    }
}
