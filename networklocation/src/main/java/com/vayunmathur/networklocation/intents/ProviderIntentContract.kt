package com.vayunmathur.networklocation.intents

import android.content.Intent

/**
 * Validated IPC contract for `:networklocation`'s exported entry points:
 * [com.vayunmathur.networklocation.service.NetworkLocationService],
 * [com.vayunmathur.networklocation.service.GeocodeService], and incoming
 * coordinate / query payloads from the platform LocationManager / Geocoder.
 */
object ProviderIntentContract {
    /** Framework bind action for the system network location provider. */
    const val ACTION_NETWORK_LOCATION_PROVIDER =
        "com.android.location.service.v3.NetworkLocationProvider"

    /** Framework bind action for the system offline geocoder provider. */
    const val ACTION_GEOCODE_PROVIDER =
        "com.android.location.service.GeocodeProvider"

    /** Minimum valid WGS-84 latitude in degrees. */
    const val MIN_LATITUDE = -90.0

    /** Maximum valid WGS-84 latitude in degrees. */
    const val MAX_LATITUDE = 90.0

    /** Minimum valid WGS-84 longitude in degrees. */
    const val MIN_LONGITUDE = -180.0

    /** Maximum valid WGS-84 longitude in degrees. */
    const val MAX_LONGITUDE = 180.0

    /**
     * Upper bound on an incoming geocoder query string. Any app on the device
     * can call `Geocoder.getFromLocationName`, so bounding the payload before
     * splitting avoids excessive allocations from hostile or malformed callers.
     */
    const val MAX_GEOCODE_QUERY_LENGTH = 512

    /** True only when [intent] carries the platform network-location bind action. */
    fun isValidNetworkLocationBind(intent: Intent?): Boolean = intent?.action == ACTION_NETWORK_LOCATION_PROVIDER

    /** True only when [intent] carries the platform geocoder bind action. */
    fun isValidGeocodeBind(intent: Intent?): Boolean = intent?.action == ACTION_GEOCODE_PROVIDER

    /** True when ([latitude], [longitude]) is a finite WGS-84 coordinate pair. */
    fun isValidCoordinate(
        latitude: Double,
        longitude: Double,
    ): Boolean =
        latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in MIN_LATITUDE..MAX_LATITUDE &&
            longitude in MIN_LONGITUDE..MAX_LONGITUDE

    /**
     * Strips NUL characters, trims surrounding whitespace, and caps [raw] to
     * [MAX_GEOCODE_QUERY_LENGTH] UTF-16 code units without splitting a surrogate
     * pair. Returns `null` when nothing usable remains.
     */
    fun sanitizeLocationQuery(raw: String): String? {
        val cleaned = raw.replace("\u0000", "").trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.length <= MAX_GEOCODE_QUERY_LENGTH) return cleaned
        val end =
            if (Character.isHighSurrogate(cleaned[MAX_GEOCODE_QUERY_LENGTH - 1])) {
                MAX_GEOCODE_QUERY_LENGTH - 1
            } else {
                MAX_GEOCODE_QUERY_LENGTH
            }
        return cleaned.substring(0, end).trim().takeIf { it.isNotEmpty() }
    }
}
