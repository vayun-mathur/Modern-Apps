package com.vayunmathur.astronomy.domain.engine

import com.vayunmathur.astronomy.data.model.SatelliteEntry
import com.vayunmathur.astronomy.domain.AstronomyNative
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Topocentric position, orbital kinematics, and illumination state for one satellite. */
data class SatelliteState(
    val altAz: AltAz,
    val raDec: RaDec,
    val slantRangeKm: Double,
    val altitudeKm: Double,
    val speedKmS: Double,
    val isSunlit: Boolean,
    val isVisible: Boolean,
    val estimatedMag: Double?,
)

/** One predicted overhead pass above the configured elevation mask (default 10°). */
data class SatellitePass(
    val riseJd: Double,
    val maxElJd: Double,
    val maxElDeg: Double,
    val setJd: Double,
    val isSunlitVisible: Boolean,
)

/** One sampled sky-arc point for a satellite's orbital path. */
data class SatelliteTrackPoint(
    val jd: Double,
    val altAz: AltAz,
    val raDec: RaDec,
)

/**
 * Pure-domain satellite propagator backed by the native Rust WGS-84 SGP4 + SDP4 +
 * station-kept J2/J4 hybrid engine in `astronomy_engine`, with a non-throwing pure-Kotlin
 * fallback for host environments (such as Layoutlib previews) where the `.so` is absent.
 */
object SatellitePropagator {
    private const val ELEMENT_STRIDE = 10
    private const val PROPAGATE_STRIDE = 10
    private const val TRACK_STRIDE = 5
    private const val PASS_STRIDE = 5
    private const val MIN_PER_DAY = 1440.0
    private const val TWO_PI = 2.0 * PI
    private const val EARTH_RADIUS_KM = 6378.137
    private const val MU_KM3_S2 = 398600.5
    private const val GEO_PERIOD_MIN = 1436.07
    private const val GEO_PERIOD_TOL_MIN = 40.0
    private const val GEO_MAX_ECC = 0.05
    private const val GEO_MAX_INC_DEG = 15.0

    /** Parses a [SatelliteEntry]'s TLE lines into the 10-double native element vector, or null if malformed. */
    fun packElements(entry: SatelliteEntry): DoubleArray? {
        val l1 = parseTleLine1(entry.tleLine1) ?: return null
        val l2 = parseTleLine2(entry.tleLine2) ?: return null
        return doubleArrayOf(
            l1.first,
            l2[0],
            l2[1],
            l2[2],
            l2[3],
            l2[4],
            l2[5],
            l1.second,
            entry.stdMag,
            if (entry.stationKept) 1.0 else 0.0,
        )
    }

    private fun parseTleLine1(l1: String): Pair<Double, Double>? {
        if (l1.length < 68) return null
        val yy = l1.substring(18, 20).trim().toIntOrNull()
        val doy = l1.substring(20, 32).trim().toDoubleOrNull()
        if (yy == null || doy == null) return null
        val year = if (yy < 57) 2000 + yy else 1900 + yy
        val bstar = parseTleExponent(l1.substring(53, 61)) ?: 0.0
        return (jan0JulianDate(year) + doy) to bstar
    }

    private fun parseTleLine2(l2: String): DoubleArray? {
        if (l2.length < 63) return null
        val inclo = l2.substring(8, 16).trim().toDoubleOrNull()
        val nodeo = l2.substring(17, 25).trim().toDoubleOrNull()
        val ecco = ("0." + l2.substring(26, 33).trim()).toDoubleOrNull()
        val argpo = l2.substring(34, 42).trim().toDoubleOrNull()
        val mo = l2.substring(43, 51).trim().toDoubleOrNull()
        val revPerDay = l2.substring(52, 63).trim().toDoubleOrNull()
        val valid =
            inclo != null &&
                nodeo != null &&
                ecco != null &&
                argpo != null &&
                mo != null &&
                revPerDay != null &&
                revPerDay > 0.0 &&
                ecco in 0.0..0.998
        return if (valid) {
            doubleArrayOf(
                inclo.toRad(),
                nodeo.toRad(),
                ecco,
                argpo.toRad(),
                mo.toRad(),
                revPerDay * TWO_PI / MIN_PER_DAY,
            )
        } else {
            null
        }
    }

    /** Returns true when the satellite's TLE describes a near-geostationary orbit. */
    fun isGeostationary(entry: SatelliteEntry): Boolean {
        val el = packElements(entry) ?: return false
        val periodMin = TWO_PI / el[6]
        val incDeg = el[1].toDeg()
        val ecc = el[3]
        return abs(periodMin - GEO_PERIOD_MIN) < GEO_PERIOD_TOL_MIN &&
            ecc < GEO_MAX_ECC &&
            incDeg < GEO_MAX_INC_DEG
    }

    /** Propagates every satellite in [entries] for [jd] and the given observer coordinates. */
    fun propagateAll(
        entries: List<SatelliteEntry>,
        jd: Double,
        latRad: Double,
        lonRad: Double,
        altKm: Double = 0.0,
    ): List<SatelliteState?> {
        if (entries.isEmpty()) return emptyList()
        val packed = entries.map { packElements(it) }
        val validIndices = packed.indices.filter { packed[it] != null }
        if (validIndices.isEmpty()) return List(entries.size) { null }

        val flat = DoubleArray(validIndices.size * ELEMENT_STRIDE)
        validIndices.forEachIndexed { pos, idx ->
            packed[idx]!!.copyInto(flat, destinationOffset = pos * ELEMENT_STRIDE)
        }

        val raw =
            if (AstronomyNative.available) {
                AstronomyNative.batchPropagateSatellites(flat, jd, latRad, lonRad, altKm)
            } else {
                fallbackBatchPropagate(flat, jd, latRad, lonRad, altKm)
            }

        val result = arrayOfNulls<SatelliteState>(entries.size)
        validIndices.forEachIndexed { pos, idx ->
            val base = pos * PROPAGATE_STRIDE
            if (base + PROPAGATE_STRIDE <= raw.size) {
                result[idx] = unpackState(raw, base)
            }
        }
        return result.toList()
    }

    /** Samples one satellite's sky arc from `centerJd - beforeMin` to `centerJd + afterMin`. */
    fun track(
        entry: SatelliteEntry,
        centerJd: Double,
        latRad: Double,
        lonRad: Double,
        altKm: Double = 0.0,
        beforeMin: Double = 5.0,
        afterMin: Double = 10.0,
        steps: Int = 60,
    ): List<SatelliteTrackPoint> {
        val el = packElements(entry) ?: return emptyList()
        val raw =
            if (AstronomyNative.available) {
                AstronomyNative.satelliteTrack(el, centerJd, latRad, lonRad, altKm, beforeMin, afterMin, steps)
            } else {
                fallbackTrack(el, centerJd, latRad, lonRad, altKm, beforeMin, afterMin, steps)
            }
        val count = raw.size / TRACK_STRIDE
        return List(count) { i ->
            val b = i * TRACK_STRIDE
            SatelliteTrackPoint(
                jd = raw[b],
                altAz = AltAz(raw[b + 1], raw[b + 2]),
                raDec = RaDec(raw[b + 3], raw[b + 4]),
            )
        }
    }

    /** Predicts upcoming passes above [minElDeg] over the next [maxDays] days. */
    fun nextPasses(
        entry: SatelliteEntry,
        startJd: Double,
        latRad: Double,
        lonRad: Double,
        altKm: Double = 0.0,
        maxDays: Double = 7.0,
        minElDeg: Double = 10.0,
        maxPasses: Int = 5,
    ): List<SatellitePass> {
        val el = packElements(entry) ?: return emptyList()
        if (!AstronomyNative.available) return emptyList()
        val raw =
            AstronomyNative.nextSatellitePasses(
                el,
                startJd,
                latRad,
                lonRad,
                altKm,
                maxDays,
                minElDeg,
                maxPasses,
            )
        val count = raw.size / PASS_STRIDE
        return List(count) { i ->
            val b = i * PASS_STRIDE
            SatellitePass(
                riseJd = raw[b],
                maxElJd = raw[b + 1],
                maxElDeg = raw[b + 2],
                setJd = raw[b + 3],
                isSunlitVisible = raw[b + 4] >= 0.5,
            )
        }
    }

    private fun unpackState(
        raw: DoubleArray,
        b: Int,
    ): SatelliteState? {
        val az = raw[b]
        val alt = raw[b + 1]
        if (!az.isFinite() || !alt.isFinite()) return null
        val magRaw = raw[b + 9]
        return SatelliteState(
            altAz = AltAz(az, alt),
            raDec = RaDec(raw[b + 2], raw[b + 3]),
            slantRangeKm = raw[b + 4],
            altitudeKm = raw[b + 5],
            speedKmS = raw[b + 6],
            isSunlit = raw[b + 7] >= 0.5,
            isVisible = raw[b + 8] >= 0.5,
            estimatedMag = magRaw.takeIf { it.isFinite() },
        )
    }

    private fun jan0JulianDate(year: Int): Double {
        val y = year - 1
        val a = y / 100
        val b = 2 - a + a / 4
        return floor(365.25 * (y + 4716)) + floor(30.6001 * 14.0) + b - 1524.5
    }

    private fun parseTleExponent(field: String): Double? {
        val s = field.trim()
        if (s.isEmpty()) return 0.0
        val (sign, rest) =
            when {
                s.startsWith('-') -> -1.0 to s.substring(1)
                s.startsWith('+') -> 1.0 to s.substring(1)
                else -> 1.0 to s
            }
        val split = rest.lastIndexOfAny(charArrayOf('+', '-')).takeIf { it > 0 } ?: rest.length
        val mant = ("0." + rest.substring(0, split)).toDoubleOrNull() ?: return null
        val exp = rest.substring(split).toIntOrNull() ?: 0
        return sign * mant * 10.0.pow(exp)
    }

    /** Minimal Keplerian fallback used only when the native Rust library is absent (e.g. Layoutlib). */
    private fun fallbackBatchPropagate(
        flat: DoubleArray,
        jd: Double,
        latRad: Double,
        lonRad: Double,
        altKm: Double,
    ): DoubleArray {
        val n = flat.size / ELEMENT_STRIDE
        val out = DoubleArray(n * PROPAGATE_STRIDE)
        val gmst = TimeEngine.gmstRad(jd)
        for (i in 0 until n) {
            val base = i * ELEMENT_STRIDE
            val st = fallbackSingle(flat, base, jd, gmst, latRad, lonRad, altKm)
            st.copyInto(out, destinationOffset = i * PROPAGATE_STRIDE)
        }
        return out
    }

    private fun fallbackTrack(
        el: DoubleArray,
        centerJd: Double,
        latRad: Double,
        lonRad: Double,
        altKm: Double,
        beforeMin: Double,
        afterMin: Double,
        steps: Int,
    ): DoubleArray {
        val clamped = steps.coerceIn(2, 240)
        val out = DoubleArray((clamped + 1) * TRACK_STRIDE)
        val startJd = centerJd - beforeMin / MIN_PER_DAY
        val span = (beforeMin + afterMin) / MIN_PER_DAY
        for (i in 0..clamped) {
            val jd = startJd + span * (i.toDouble() / clamped)
            val st = fallbackSingle(el, 0, jd, TimeEngine.gmstRad(jd), latRad, lonRad, altKm)
            val o = i * TRACK_STRIDE
            out[o] = jd
            out[o + 1] = st[0]
            out[o + 2] = st[1]
            out[o + 3] = st[2]
            out[o + 4] = st[3]
        }
        return out
    }

    private fun fallbackSingle(
        el: DoubleArray,
        b: Int,
        jd: Double,
        gmst: Double,
        latRad: Double,
        lonRad: Double,
        altKm: Double,
    ): DoubleArray {
        val tsinceMin = (jd - el[b]) * MIN_PER_DAY
        val inc = el[b + 1]
        val raan = el[b + 2]
        val argp = el[b + 4]
        val no = el[b + 6]
        val nRadS = no / 60.0
        val aKm = (MU_KM3_S2 / (nRadS * nRadS)).pow(1.0 / 3.0)
        val u = (el[b + 5] + no * tsinceMin + argp).normalize2Pi()
        val xEci = aKm * (cos(raan) * cos(u) - sin(raan) * sin(u) * cos(inc))
        val yEci = aKm * (sin(raan) * cos(u) + cos(raan) * sin(u) * cos(inc))
        val zEci = aKm * (sin(u) * sin(inc))

        val xEcef = xEci * cos(gmst) + yEci * sin(gmst)
        val yEcef = -xEci * sin(gmst) + yEci * cos(gmst)
        val ox = (EARTH_RADIUS_KM + altKm) * cos(latRad) * cos(lonRad)
        val oy = (EARTH_RADIUS_KM + altKm) * cos(latRad) * sin(lonRad)
        val oz = (EARTH_RADIUS_KM + altKm) * sin(latRad)
        val dx = xEcef - ox
        val dy = yEcef - oy
        val dz = zEci - oz
        val east = -sin(lonRad) * dx + cos(lonRad) * dy
        val north = -sin(latRad) * cos(lonRad) * dx - sin(latRad) * sin(lonRad) * dy + cos(latRad) * dz
        val up = cos(latRad) * cos(lonRad) * dx + cos(latRad) * sin(lonRad) * dy + sin(latRad) * dz
        val range = sqrt(east * east + north * north + up * up).coerceAtLeast(1e-6)
        val alt = asin((up / range).coerceIn(-1.0, 1.0))
        val az = atan2(east, north).normalize2Pi()
        val raDec = CoordinateTransforms.altAzToRaDec(AltAz(az, alt), (gmst + lonRad).normalize2Pi(), latRad)
        val speed = sqrt(MU_KM3_S2 / aKm)
        return doubleArrayOf(
            az,
            alt,
            raDec.raRad,
            raDec.decRad,
            range,
            aKm - EARTH_RADIUS_KM,
            speed,
            1.0,
            0.0,
            el[b + 8],
        )
    }
}
