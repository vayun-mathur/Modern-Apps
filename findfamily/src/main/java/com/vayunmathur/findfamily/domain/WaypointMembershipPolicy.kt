package com.vayunmathur.findfamily.domain

/** Pure geometry and label of one saved place (waypoint). */
data class WaypointZone(
    val id: Long,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val rangeMeters: Double,
)

/** Result of evaluating a fix against all saved places. */
data class MembershipResolution(
    val waypointId: Long?,
    val waypointName: String?,
)

/** Pure decision for whether a location update should fire an arrival/departure alert. */
sealed interface EntryExitEvent {
    /** No waypoint transition notification should fire. */
    data object None : EntryExitEvent

    /** A peer entered [waypointName]. */
    data class Entered(
        val waypointName: String,
    ) : EntryExitEvent

    /** A peer departed [waypointName]. */
    data class Exited(
        val waypointName: String,
    ) : EntryExitEvent
}

/** Inputs to [WaypointMembershipPolicy.shouldGeocode]. */
data class GeocodeCheckInput(
    val resolvedWaypointName: String?,
    val currentLocationName: String,
    val lastGeocodedLat: Double?,
    val lastGeocodedLon: Double?,
    val fixLat: Double,
    val fixLon: Double,
)

/** Inputs to [WaypointMembershipPolicy.entryExitEvent]. */
data class EntryExitInput(
    val isSelf: Boolean,
    val previousWaypointId: Long?,
    val currentWaypointId: Long?,
    val currentWaypointName: String?,
    val previousWaypointName: String?,
    val notifyTransitions: Boolean,
)

/** Inputs to [WaypointMembershipPolicy.nextLocationChangeEpochSec]. */
data class LocationChangeTimeInput(
    val previousWaypointId: Long?,
    val currentWaypointId: Long?,
    val previousLocationName: String,
    val newLocationName: String,
    val previousChangeEpochSec: Long,
    val fixTimestampEpochSec: Long,
)

/**
 * Pure policy for saved-place membership, display-name resolution, geocode
 * throttling, arrival auto-toggles, and entry/exit & low-battery alerts.
 *
 * Shared by self enrichment, inbound peer enrichment, arrival auto-toggles,
 * and waypoint CRUD reconciliation so all four paths agree identically on
 * accuracy gating (100 m) and enter/exit hysteresis (1.2x).
 */
object WaypointMembershipPolicy {
    /** Initial unresolved place label written when a self user row is created. */
    const val UNNAMED_LOCATION: String = "Unnamed Location"

    /** Fallback label when outside all saved places and reverse-geocoding is unavailable. */
    const val UNKNOWN_LOCATION: String = "Unknown Location"

    /** Battery percentage at or below which a peer low-battery alert fires once per crossing. */
    const val LOW_BATTERY_THRESHOLD: Float = 15f

    /** Assumed prior battery when no previous peer fix exists. */
    const val FULL_BATTERY: Float = 100f

    /** Minimum movement (meters) outside saved places before re-querying the system Geocoder. */
    const val GEOCODE_REUSE_RADIUS_METERS: Double = 50.0

    /**
     * Resolves which saved place (if any) a fix belongs to, honouring the
     * 100 m accuracy gate and 1.2x exit hysteresis from [NoShowPolicy].
     *
     * - Coarse fixes (> 100 m) keep [previousWaypointId] if that zone still
     *   exists (picking up any rename), or clear to null if it was deleted.
     * - Accurate fixes enter any zone whose radius contains the whole error
     *   circle (`distance + accuracy < range`). When multiple zones match,
     *   the most specific (smallest radius, then nearest centre) wins.
     * - If no zone is entered, [previousWaypointId] is retained while still
     *   inside the 1.2x exit hysteresis margin (`distance - accuracy < 1.2 * range`).
     */
    fun resolveWaypoint(
        previousWaypointId: Long?,
        fixLat: Double,
        fixLon: Double,
        fixAccuracyMeters: Double,
        zones: List<WaypointZone>,
    ): MembershipResolution {
        val previousZone = previousWaypointId?.let { id -> zones.firstOrNull { it.id == id } }
        if (!NoShowPolicy.isAccurateEnough(fixAccuracyMeters)) {
            return MembershipResolution(previousZone?.id, previousZone?.name)
        }
        val entered =
            zones
                .mapNotNull { zone ->
                    val dist = NoShowPolicy.haversineMeters(fixLat, fixLon, zone.latitude, zone.longitude)
                    if (NoShowPolicy.isEnterInside(dist, fixAccuracyMeters, zone.rangeMeters)) {
                        zone to dist
                    } else {
                        null
                    }
                }.minWithOrNull(
                    compareBy<Pair<WaypointZone, Double>>(
                        { it.first.rangeMeters },
                        { it.second },
                        { it.first.id },
                    ),
                )?.first
        if (entered != null) {
            return MembershipResolution(entered.id, entered.name)
        }
        if (previousZone != null) {
            val prevDist =
                NoShowPolicy.haversineMeters(
                    fixLat,
                    fixLon,
                    previousZone.latitude,
                    previousZone.longitude,
                )
            if (NoShowPolicy.isStillInside(prevDist, fixAccuracyMeters, previousZone.rangeMeters)) {
                return MembershipResolution(previousZone.id, previousZone.name)
            }
        }
        return MembershipResolution(null, null)
    }

    /**
     * Returns every saved place ID that the fix proves arrival inside
     * (`distance + accuracy < range` with accuracy <= 100 m), for arrival
     * auto-toggles (GitHub #406).
     */
    fun insideWaypointIdsForArrival(
        fixLat: Double,
        fixLon: Double,
        fixAccuracyMeters: Double,
        zones: List<WaypointZone>,
    ): List<Long> {
        if (!NoShowPolicy.isAccurateEnough(fixAccuracyMeters)) return emptyList()
        return zones.mapNotNull { zone ->
            val dist = NoShowPolicy.haversineMeters(fixLat, fixLon, zone.latitude, zone.longitude)
            zone.id.takeIf { NoShowPolicy.isEnterInside(dist, fixAccuracyMeters, zone.rangeMeters) }
        }
    }

    /**
     * True iff the caller should reverse-geocode `(fixLat, fixLon)` to refresh
     * the outside-waypoint display name. Skips network geocoding when inside a
     * saved place or when a valid address was already resolved within
     * [GEOCODE_REUSE_RADIUS_METERS].
     */
    fun shouldGeocode(input: GeocodeCheckInput): Boolean {
        if (input.resolvedWaypointName != null) return false
        val isPlaceholder =
            input.currentLocationName.isBlank() ||
                input.currentLocationName == UNNAMED_LOCATION ||
                input.currentLocationName == UNKNOWN_LOCATION
        if (isPlaceholder) return true
        val prevLat = input.lastGeocodedLat ?: return true
        val prevLon = input.lastGeocodedLon ?: return true
        val moved = NoShowPolicy.haversineMeters(prevLat, prevLon, input.fixLat, input.fixLon)
        return moved >= GEOCODE_REUSE_RADIUS_METERS
    }

    /**
     * True iff a peer's battery just crossed down to or below
     * [LOW_BATTERY_THRESHOLD]. Never fires for self, for powered-off network
     * sightings (which carry sentinel 0), or for invalid/unknown readings.
     */
    fun shouldNotifyLowBattery(
        isSelf: Boolean,
        isNetworkSighting: Boolean,
        currentBattery: Float,
        previousBattery: Float?,
    ): Boolean {
        if (isSelf || isNetworkSighting) return false
        if (!currentBattery.isFinite() || currentBattery < 0f || currentBattery > LOW_BATTERY_THRESHOLD) {
            return false
        }
        val prev = previousBattery?.takeIf { it.isFinite() && it >= 0f } ?: FULL_BATTERY
        return prev > LOW_BATTERY_THRESHOLD
    }

    /** Decides whether an arrival or departure notification should fire. */
    fun entryExitEvent(input: EntryExitInput): EntryExitEvent {
        if (input.isSelf || !input.notifyTransitions) return EntryExitEvent.None
        if (input.currentWaypointId == input.previousWaypointId) return EntryExitEvent.None
        if (input.currentWaypointId != null) {
            val name = input.currentWaypointName ?: UNKNOWN_LOCATION
            return EntryExitEvent.Entered(name)
        }
        if (input.previousWaypointId != null) {
            val name = input.previousWaypointName ?: UNKNOWN_LOCATION
            return EntryExitEvent.Exited(name)
        }
        return EntryExitEvent.None
    }

    /**
     * Computes the updated `lastLocationChangeTime` (epoch seconds). Renaming
     * a saved place while the person remains in the same place preserves their
     * dwell time; entering, exiting, or changing outside-place address stamps
     * the fix's measured time.
     */
    fun nextLocationChangeEpochSec(input: LocationChangeTimeInput): Long {
        if (input.currentWaypointId != null && input.currentWaypointId == input.previousWaypointId) {
            return input.previousChangeEpochSec
        }
        val changed =
            input.currentWaypointId != input.previousWaypointId ||
                input.newLocationName != input.previousLocationName
        return if (changed) input.fixTimestampEpochSec else input.previousChangeEpochSec
    }
}
