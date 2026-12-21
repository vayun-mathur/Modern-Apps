package com.vayunmathur.findfamily.domain

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Pure snapshot of one platform location fix for selection and validation.
 *
 * Zero Android dependencies so fix acceptance rules are deterministic and
 * unit-testable on the host JVM.
 */
data class FixCandidate(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val elapsedRealtimeNanos: Long,
)

/**
 * Single source of truth for fix validation, best-fix selection, and
 * monotonic measured-time derivation.
 *
 * Shared by self-fix intake, inbound peer-fix filtering, crowd-finding
 * sighting gates, and shutdown/low-battery parting reports so every path
 * agrees on WGS84 bounds, the 100 m accuracy ceiling, and monotonic age.
 */
object FixPolicy {
    /**
     * Maximum accuracy radius (meters) a fix may carry to be held, published,
     * stored, or used for crowd sightings. Mirrors [NoShowPolicy.NO_SHOW_MAX_ACCURACY_METERS].
     */
    const val MAX_FIX_ACCURACY_METERS: Double = NoShowPolicy.NO_SHOW_MAX_ACCURACY_METERS

    /**
     * How stale the held fix must be before a less accurate fix at the same
     * spot replaces it. Long enough that coarse network jitter cannot displace
     * a fresh GPS fix, short enough that losing GPS does not freeze the pin.
     */
    val FIX_MAX_AGE_NANOS: Long = 2.minutes.inWholeNanoseconds

    /**
     * Scale applied to the combined error radii when deciding whether a newer
     * fix with worse accuracy nonetheless proves real movement (~95 % circles
     * no longer overlap).
     */
    const val DISPLACEMENT_REPLACE_SCALE: Double = 2.0

    private const val NANOS_PER_MILLI: Long = 1_000_000L
    private const val MAX_LATITUDE: Double = 90.0
    private const val MAX_LONGITUDE: Double = 180.0

    /** True iff [lat] and [lon] are finite WGS84 coordinates. */
    fun isValidCoordinate(
        lat: Double,
        lon: Double,
    ): Boolean =
        lat.isFinite() &&
            lon.isFinite() &&
            lat in -MAX_LATITUDE..MAX_LATITUDE &&
            lon in -MAX_LONGITUDE..MAX_LONGITUDE

    /** True iff [accuracyMeters] is present and within [MAX_FIX_ACCURACY_METERS]. */
    fun isUsableAccuracy(accuracyMeters: Double?): Boolean =
        accuracyMeters != null && NoShowPolicy.isAccurateEnough(accuracyMeters)

    /** True iff a fix carries valid WGS84 coordinates and usable accuracy. */
    fun isAcceptableFix(
        lat: Double,
        lon: Double,
        accuracyMeters: Double?,
    ): Boolean = isValidCoordinate(lat, lon) && isUsableAccuracy(accuracyMeters)

    /**
     * Decides whether [candidate] should replace [held] as the device's best
     * recent fix.
     *
     * Rules:
     * 1. Invalid coordinates or accuracy above [MAX_FIX_ACCURACY_METERS] are
     *    always rejected.
     * 2. With no held fix, any acceptable candidate wins.
     * 3. A fix not strictly newer on the monotonic clock (`elapsedRealtimeNanos`)
     *    is ignored.
     * 4. A newer fix replaces [held] when it is at least as accurate, when
     *    [held] is older than [FIX_MAX_AGE_NANOS], or when the two fixes'
     *    ~95 % error circles do not overlap (proving real displacement even if
     *    accuracy degraded, e.g. moving indoors from GPS to Wi-Fi).
     */
    fun shouldAcceptFix(
        candidate: FixCandidate,
        held: FixCandidate?,
    ): Boolean {
        if (!isAcceptableFix(candidate.latitude, candidate.longitude, candidate.accuracyMeters)) {
            return false
        }
        if (held == null) return true
        val ageNanos = candidate.elapsedRealtimeNanos - held.elapsedRealtimeNanos
        if (ageNanos <= 0L) return false
        if (ageNanos > FIX_MAX_AGE_NANOS || candidate.accuracyMeters <= held.accuracyMeters) {
            return true
        }
        val distance =
            NoShowPolicy.haversineMeters(
                held.latitude,
                held.longitude,
                candidate.latitude,
                candidate.longitude,
            )
        return distance > DISPLACEMENT_REPLACE_SCALE * (held.accuracyMeters + candidate.accuracyMeters)
    }

    /**
     * Derives when a fix was actually measured using the monotonic clock rather
     * than wall-clock `Location.time` (which NTP or user clock steps can shift).
     */
    fun measuredAt(
        fixElapsedNanos: Long,
        nowElapsedNanos: Long,
        wallNow: Instant,
    ): Instant {
        val ageMs = ((nowElapsedNanos - fixElapsedNanos) / NANOS_PER_MILLI).coerceAtLeast(0L)
        return wallNow - ageMs.milliseconds
    }
}
