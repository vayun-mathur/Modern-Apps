package com.vayunmathur.library.intents.astronomy

import kotlinx.serialization.Serializable

/** Maximum characters in a tonight summary; provider and host both enforce it. */
const val MAX_TONIGHT_SUMMARY_CHARS = 600

/**
 * Input for Astronomy's `TonightIntent`: an optional observer location.
 *
 * Both coordinates must be supplied together, or neither (the Astronomy app
 * then uses its saved observer location). Ranges are validated provider-side:
 * latitude in [-90, 90], longitude in [-180, 180], both finite.
 */
@Serializable
data class TonightQuery(
    val latitude: Double? = null,
    val longitude: Double? = null,
)

/**
 * Tonight's visible-highlights summary from the Astronomy app.
 *
 * [summary] is short capped text (at most [MAX_TONIGHT_SUMMARY_CHARS]
 * characters): sunset/sunrise, Moon phase and rise/set, and the brightest
 * visible planets. It is deliberately not an ephemeris table — no per-object
 * rise/set/altitude rows cross the wire. [error] is non-null only when no
 * summary could be computed (invalid or missing location); [summary] is
 * empty in that case.
 */
@Serializable
data class AstronomyTonightData(
    val summary: String = "",
    val error: String? = null,
)
