package com.vayunmathur.astronomy.domain.engine

import kotlin.math.cos
import kotlin.math.sin

/** Computes the Moon's position, distance, and phase from the Julian date. */
object LunarCalculator {
    /** The Moon's equatorial position, distance, and phase quantities at one instant. */
    data class MoonResult(
        val raDec: RaDec,
        val distanceKm: Double,
        val phase: Double,
        val illumination: Double,
        val ageDays: Double,
        val eclipticLonRad: Double,
        val eclipticLatRad: Double,
    )

    fun calc(jd: Double): MoonResult {
        val d = jd - TimeEngine.J2000

        fun norm(v: Double): Double = ((v % 360.0) + 360.0) % 360.0
        val meanLongitudeDeg = norm(218.316 + 13.176396 * d)
        val moonMeanAnomalyDeg = norm(134.963 + 13.064993 * d)
        val sunMeanAnomalyDeg = norm(357.529 + 0.98560028 * d)
        val meanElongationDeg = norm(297.850 + 12.190749 * d)
        val latitudeArgumentDeg = norm(93.272 + 13.229350 * d)

        val meanLongitudeRad = meanLongitudeDeg.toRad()
        val moonMeanAnomalyRad = moonMeanAnomalyDeg.toRad()
        val sunMeanAnomalyRad = sunMeanAnomalyDeg.toRad()
        val meanElongationRad = meanElongationDeg.toRad()
        val latitudeArgumentRad = latitudeArgumentDeg.toRad()

        var sigmaL = 0.0
        sigmaL += 6288774 * sin(moonMeanAnomalyRad)
        sigmaL += 1274027 * sin(2 * meanElongationRad - moonMeanAnomalyRad)
        sigmaL += 658314 * sin(2 * meanElongationRad)
        sigmaL += 213618 * sin(2 * moonMeanAnomalyRad)
        sigmaL += -185116 * sin(sunMeanAnomalyRad)
        sigmaL += -114332 * sin(2 * latitudeArgumentRad)
        sigmaL += 58793 * sin(2 * meanElongationRad - 2 * moonMeanAnomalyRad)
        sigmaL += 57066 * sin(2 * meanElongationRad - sunMeanAnomalyRad - moonMeanAnomalyRad)
        sigmaL += 53322 * sin(2 * meanElongationRad + moonMeanAnomalyRad)
        sigmaL += 45728 * sin(2 * meanElongationRad - sunMeanAnomalyRad)
        sigmaL += -40923 * sin(moonMeanAnomalyRad - sunMeanAnomalyRad)
        sigmaL += -34720 * sin(meanElongationRad)
        sigmaL += -30383 * sin(sunMeanAnomalyRad + moonMeanAnomalyRad)

        var sigmaB = 0.0
        sigmaB += 5128122 * sin(latitudeArgumentRad)
        sigmaB += 280602 * sin(moonMeanAnomalyRad + latitudeArgumentRad)
        sigmaB += 277693 * sin(moonMeanAnomalyRad - latitudeArgumentRad)
        sigmaB += 173237 * sin(2 * meanElongationRad - latitudeArgumentRad)
        sigmaB += 55413 * sin(2 * meanElongationRad - moonMeanAnomalyRad + latitudeArgumentRad)

        var sigmaR = 0.0
        sigmaR += -20905355 * cos(moonMeanAnomalyRad)
        sigmaR += -3699111 * cos(2 * meanElongationRad - moonMeanAnomalyRad)
        sigmaR += -2955968 * cos(2 * meanElongationRad)
        sigmaR += -569925 * cos(2 * moonMeanAnomalyRad)

        val lonDeg = meanLongitudeDeg + sigmaL / 1000000.0
        val latDeg = sigmaB / 1000000.0
        // sigmaR coefficients are metres (the largest term, -20905355, is
        // -20905.355 km expressed in metres), so they add to the metre
        // base directly; dividing by 1000 first shrank the Moon's real
        // ~+/-25000 km distance swing to ~+/-25 m in the returned km value.
        val distMeters = 385000560.0 + sigmaR

        val lonRad = lonDeg.toRad().normalize2Pi()
        val latRad = latDeg.toRad()

        val obliq = TimeEngine.meanObliquityRad(jd)
        val raDec = CoordinateTransforms.eclipticToRaDec(Ecliptic(lonRad, latRad), obliq)
        val sun = SolarCalculator.calc(jd)
        val elongation = (lonRad - sun.eclipticLonRad).normalizePi()
        val phase = (((meanElongationDeg / 360.0) % 1.0) + 1.0) % 1.0
        val illumination = (1 - cos(elongation)) / 2.0
        val age = phase * 29.53058867
        return MoonResult(raDec, distMeters / 1000.0, phase, illumination.coerceIn(0.0, 1.0), age, lonRad, latRad)
    }

    fun phaseName(phase: Double): String =
        when {
            phase < 0.03 || phase > 0.97 -> "New Moon"
            phase < 0.22 -> "Waxing Crescent"
            phase < 0.28 -> "First Quarter"
            phase < 0.47 -> "Waxing Gibbous"
            phase < 0.53 -> "Full Moon"
            phase < 0.72 -> "Waning Gibbous"
            phase < 0.78 -> "Last Quarter"
            else -> "Waning Crescent"
        }
}
