package com.vayunmathur.astronomy.intents

import com.vayunmathur.astronomy.data.model.OrbitalElements
import com.vayunmathur.astronomy.domain.engine.CoordinateTransforms
import com.vayunmathur.astronomy.domain.engine.LunarCalculator
import com.vayunmathur.astronomy.domain.engine.PlanetaryCalculator
import com.vayunmathur.astronomy.domain.engine.RiseSetCalculator
import com.vayunmathur.astronomy.domain.engine.TimeEngine
import com.vayunmathur.astronomy.domain.engine.toRad
import com.vayunmathur.library.intents.astronomy.MAX_TONIGHT_SUMMARY_CHARS
import com.vayunmathur.library.intents.astronomy.TonightQuery
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Maximum number of planets named in the summary. */
internal const val MAX_TONIGHT_PLANETS = 3

private const val MIN_LAT_DEG = -90.0
private const val MAX_LAT_DEG = 90.0
private const val MIN_LON_DEG = -180.0
private const val MAX_LON_DEG = 180.0
private const val ELLIPSIS_LENGTH = 3

/**
 * Resolves the observer location for a [TonightQuery]: the explicit pair when
 * supplied, otherwise the saved pair. Returns null with the reason in
 * [TonightLocationResult.error] when the input is incomplete, non-finite or
 * out of range, or when no location is available at all.
 */
internal sealed interface TonightLocationResult {
    data class Resolved(
        val latDeg: Double,
        val lonDeg: Double,
    ) : TonightLocationResult

    data class Rejected(
        val error: String,
    ) : TonightLocationResult
}

internal fun resolveTonightLocation(
    query: TonightQuery,
    savedLatDeg: Double?,
    savedLonDeg: Double?,
): TonightLocationResult {
    val lat = query.latitude
    val lon = query.longitude
    if ((lat == null) != (lon == null)) {
        return TonightLocationResult.Rejected("latitude and longitude must be provided together")
    }
    val resolvedLat = lat ?: savedLatDeg
    val resolvedLon = lon ?: savedLonDeg
    if (resolvedLat == null || resolvedLon == null) {
        return TonightLocationResult.Rejected("no location provided and no saved location in Astronomy")
    }
    if (!resolvedLat.isFinite() || !resolvedLon.isFinite()) {
        return TonightLocationResult.Rejected("latitude and longitude must be finite")
    }
    if (resolvedLat !in MIN_LAT_DEG..MAX_LAT_DEG) {
        return TonightLocationResult.Rejected("latitude out of range (-90 to 90)")
    }
    if (resolvedLon !in MIN_LON_DEG..MAX_LON_DEG) {
        return TonightLocationResult.Rejected("longitude out of range (-180 to 180)")
    }
    return TonightLocationResult.Resolved(resolvedLat, resolvedLon)
}

/** Caps [text] at [MAX_TONIGHT_SUMMARY_CHARS], marking any truncation. */
internal fun capTonightSummary(text: String): String =
    if (text.length <= MAX_TONIGHT_SUMMARY_CHARS) {
        text
    } else {
        text.take(MAX_TONIGHT_SUMMARY_CHARS - ELLIPSIS_LENGTH).trimEnd() + "..."
    }

/**
 * Builds tonight's highlights summary from the app's existing domain code:
 * [RiseSetCalculator] for Sun/Moon rise and set, [LunarCalculator] for phase,
 * and [PlanetaryCalculator] for the brightest planets above the horizon in
 * the evening. [formatTime] renders an epoch-millis instant for the user;
 * injecting it keeps this pure and deterministic in tests.
 */
@OptIn(ExperimentalTime::class)
internal fun buildTonightSummary(
    latDeg: Double,
    lonDeg: Double,
    nowMillis: Long,
    planets: List<OrbitalElements>,
    earth: OrbitalElements?,
    formatTime: (Long) -> String,
): String {
    val latRad = latDeg.toRad()
    val lonRad = lonDeg.toRad()
    val jdNow = TimeEngine.instantToJulianDate(Instant.fromEpochMilliseconds(nowMillis))
    val jd0 = floor(jdNow - 0.5) + 0.5

    fun formatJd(jd: Double?): String? =
        jd?.let { formatTime(TimeEngine.julianDateToInstant(it).toEpochMilliseconds()) }

    val sun = RiseSetCalculator.sunRiseSet(jd0, latRad, lonRad)
    val sunPart =
        when {
            sun.isCircumpolar -> "Sun does not set tonight (circumpolar)"
            sun.isNeverUp -> "Sun does not rise today (polar night)"
            else ->
                listOfNotNull(
                    formatJd(sun.riseJd)?.let { "sunrise $it" },
                    formatJd(sun.setJd)?.let { "sunset $it" },
                ).joinToString(", ").ifBlank { null }
        }

    // Evening reference: shortly after sunset, or late evening when the Sun
    // has no set time (polar day/night).
    val eveningJd = sun.setJd?.plus(1.5 / 24.0) ?: (jd0 + 21.0 / 24.0)
    val moon = LunarCalculator.calc(eveningJd)
    val moonRiseSet = RiseSetCalculator.moonRiseSet(jd0, latRad, lonRad)
    val moonTimes =
        listOfNotNull(
            formatJd(moonRiseSet.riseJd)?.let { "rises $it" },
            formatJd(moonRiseSet.setJd)?.let { "sets $it" },
        ).joinToString(", ")
    val moonPart =
        buildString {
            append("Moon: ")
            append(LunarCalculator.phaseName(moon.phase))
            append(", ")
            append((moon.illumination * 100).roundToInt())
            append("% lit")
            if (moonTimes.isNotBlank()) append(", $moonTimes")
        }

    val planetPart =
        visiblePlanetNames(planets, earth, eveningJd, latRad, lonRad)
            .takeIf { it.isNotEmpty() }
            ?.let { names -> "Visible planets: ${names.joinToString(", ")}" }

    val parts = listOfNotNull(sunPart?.let { "Sun: $it" }, moonPart, planetPart)
    return capTonightSummary("Tonight: " + parts.joinToString(". ") + ".")
}

/** Names of the brightest planets above the horizon at [jd], brightest first. */
@OptIn(ExperimentalTime::class)
private fun visiblePlanetNames(
    planets: List<OrbitalElements>,
    earth: OrbitalElements?,
    jd: Double,
    latRad: Double,
    lonRad: Double,
): List<String> {
    if (earth == null) return emptyList()
    val lst = TimeEngine.lstRad(jd, lonRad)
    return PlanetaryCalculator
        .calcAll(planets, earth, jd)
        .mapNotNull { result ->
            val magnitude = result.magnitude ?: return@mapNotNull null
            val altAz = CoordinateTransforms.raDecToAltAz(result.raDec, lst, latRad)
            if (altAz.altDeg <= 0.0) return@mapNotNull null
            result.name to magnitude
        }.sortedBy { it.second }
        .take(MAX_TONIGHT_PLANETS)
        .map { (name, magnitude) -> "$name (mag ${"%.1f".format(magnitude)})" }
}
