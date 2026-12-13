package com.vayunmathur.findfamily.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** WGS84 coordinate (wire + storage form, nested `coord` in JSON). */
@Serializable
data class Coord(val lat: Double, val lon: Double) {
    companion object { val ZERO = Coord(0.0, 0.0) }
}

/** Great-circle distance in meters (haversine, R=6371000). */
fun haversineMeters(a: Coord, b: Coord): Double {
    val halfDLat = (b.lat - a.lat) * PI / 360.0
    val halfDLon = (b.lon - a.lon) * PI / 360.0
    val s = sin(halfDLat) * sin(halfDLat) +
        cos(a.lat * PI / 180.0) * cos(b.lat * PI / 180.0) * sin(halfDLon) * sin(halfDLon)
    return 2.0 * 6_371_000.0 * asin(sqrt(s.coerceIn(0.0, 1.0)))
}

@Serializable
enum class RequestStatus { MUTUAL_CONNECTION, AWAITING_REQUEST, AWAITING_RESPONSE }

/** Why a fix was published. New values must stay supplementary to LIVE (spec §4). */
@Serializable
enum class LocationSource { LIVE, SHUTDOWN, BATTERY_LOW, NETWORK_SIGHTING, UNKNOWN }

/**
 * Wire form exchanged with peers (epoch millis, unsigned ids). `source` is a
 * plain string so an unrecognised value degrades to UNKNOWN, never LIVE.
 */
@Serializable
data class LocationValueCompatible(
    val id: ULong = 0uL,
    val userid: ULong,
    val coord: Coord,
    val speed: Float,
    val acc: Float,
    val timestamp: Long,
    val battery: Float,
    val sleep: Boolean? = null,
    val senderPlatform: String? = null,
    val pairId: String? = null,
    val reportedAt: Long? = null,
    val source: String? = null,
) {
    fun sourceOrDefault(): LocationSource = when (source) {
        null -> LocationSource.LIVE
        else -> LocationSource.entries.firstOrNull { it.name == source } ?: LocationSource.UNKNOWN
    }
}

/** Canonical auto-toggle durations (seconds): 15m..1w. */
val AUTO_TOGGLE_SECONDS: List<Long> =
    listOf(900, 1800, 3600, 7200, 14400, 21600, 43200, 86400, 172800, 604800)
