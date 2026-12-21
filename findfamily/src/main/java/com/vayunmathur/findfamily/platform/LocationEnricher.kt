package com.vayunmathur.findfamily.platform

import android.content.Context
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.domain.EntryExitEvent
import com.vayunmathur.findfamily.domain.EntryExitInput
import com.vayunmathur.findfamily.domain.GeocodeCheckInput
import com.vayunmathur.findfamily.domain.IngestSequencing
import com.vayunmathur.findfamily.domain.LocationChangeTimeInput
import com.vayunmathur.findfamily.domain.WaypointMembershipPolicy
import com.vayunmathur.findfamily.domain.WaypointZone
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** Notification hooks fired by [LocationEnricher] for peer location transitions. */
internal data class EnrichmentCallbacks(
    val onLowBattery: (User) -> Unit = {},
    val onEntryExit: (user: User, waypointName: String, arrival: Boolean) -> Unit = { _, _, _ -> },
) {
    /** Shared no-op callbacks for silent enrichment (self updates and waypoint CRUD). */
    companion object {
        val NONE = EnrichmentCallbacks()
    }
}

private data class GeocodedPlace(
    val lat: Double,
    val lon: Double,
    val label: String,
)

/**
 * First-class location enrichment engine shared by self updates, inbound peer
 * batches, and saved-place (waypoint) create/edit/rename/delete operations.
 *
 * All writes to `User.locationName` / `User.lastWaypointId` are serialized
 * through [reconcileMutex] so service heartbeats, live WebSocket deliveries,
 * and UI waypoint edits never clobber each other. Outside-waypoint reverse
 * geocoding is throttled by [WaypointMembershipPolicy.GEOCODE_REUSE_RADIUS_METERS]
 * so stationary users do not repeatedly hit the system Geocoder.
 */
internal class LocationEnricher(
    private val geocode: suspend (Double, Double) -> String?,
) {
    /** Enriches the self user row from its current fix (never fires alerts). */
    suspend fun enrichSelf(
        repository: FindFamilyRepository,
        selfId: Long,
        fix: LocationValue,
    ) {
        reconcileMutex.withLock {
            val selfUser = repository.getUser(selfId) ?: return
            val zones = repository.waypointStore.getAll().toZones()
            applyEnrichment(
                repository = repository,
                user = selfUser,
                fix = fix,
                previousFix = null,
                zones = zones,
                isSelf = true,
                notifyTransitions = false,
                callbacks = EnrichmentCallbacks.NONE,
            )
        }
    }

    /**
     * Enriches every user affected by an inbound batch of peer fixes (and also
     * refreshes self when [previousLatestByUser] holds a stored self fix).
     */
    suspend fun enrichBatch(
        repository: FindFamilyRepository,
        selfId: Long,
        acceptedFixes: List<LocationValue>,
        previousLatestByUser: Map<Long, LocationValue>,
        callbacks: EnrichmentCallbacks,
    ) {
        reconcileMutex.withLock {
            val currentUsers = repository.getAllUsers()
            val zones = repository.waypointStore.getAll().toZones()
            for (user in currentUsers) {
                val isSelf = selfId != 0L && user.id == selfId
                val fix = selectBatchFix(user.id, isSelf, acceptedFixes, previousLatestByUser) ?: continue
                applyEnrichment(
                    repository = repository,
                    user = user,
                    fix = fix,
                    previousFix = previousLatestByUser[user.id],
                    zones = zones,
                    isSelf = isSelf,
                    notifyTransitions = true,
                    callbacks = callbacks,
                )
            }
        }
    }

    /**
     * Silently re-evaluates every user's `locationName` and `lastWaypointId`
     * against the current saved places (e.g. after creating, renaming, moving,
     * resizing, or deleting a waypoint). Never fires entry/exit or battery alerts.
     */
    suspend fun reconcileAllUsers(
        repository: FindFamilyRepository,
        deletedWaypointName: String? = null,
    ) {
        reconcileMutex.withLock {
            val users = repository.getAllUsers()
            val zones = repository.waypointStore.getAll().toZones()
            val latestByUser = repository.latestLocationsOnce().associateBy { it.userid }
            for (user in users) {
                val fix = latestByUser[user.id]
                if (fix != null) {
                    applyEnrichment(
                        repository = repository,
                        user = user,
                        fix = fix,
                        previousFix = null,
                        zones = zones,
                        isSelf = true,
                        notifyTransitions = false,
                        callbacks = EnrichmentCallbacks.NONE,
                    )
                } else if (
                    deletedWaypointName != null &&
                    user.lastWaypointId == null &&
                    user.locationName == deletedWaypointName
                ) {
                    repository.updateLocationMeta(
                        id = user.id,
                        locationName = WaypointMembershipPolicy.UNKNOWN_LOCATION,
                        lastWaypointId = null,
                        lastLocationChangeTime = user.lastLocationChangeTime.epochSeconds,
                    )
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private suspend fun applyEnrichment(
        repository: FindFamilyRepository,
        user: User,
        fix: LocationValue,
        previousFix: LocationValue?,
        zones: List<WaypointZone>,
        isSelf: Boolean,
        notifyTransitions: Boolean,
        callbacks: EnrichmentCallbacks,
    ) {
        val lowBattery =
            notifyTransitions &&
                WaypointMembershipPolicy.shouldNotifyLowBattery(
                    isSelf = isSelf,
                    isNetworkSighting = fix.source == LocationSource.NETWORK_SIGHTING,
                    currentBattery = fix.battery,
                    previousBattery = previousFix?.battery,
                )
        if (lowBattery) callbacks.onLowBattery(user)

        val resolution =
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId = user.lastWaypointId,
                fixLat = fix.coord.lat,
                fixLon = fix.coord.lon,
                fixAccuracyMeters = fix.acc.toDouble(),
                zones = zones,
            )
        val displayName = resolveDisplayName(user, fix, resolution.waypointName)
        if (resolution.waypointId != user.lastWaypointId || displayName != user.locationName) {
            val changeEpochSec =
                WaypointMembershipPolicy.nextLocationChangeEpochSec(
                    LocationChangeTimeInput(
                        previousWaypointId = user.lastWaypointId,
                        currentWaypointId = resolution.waypointId,
                        previousLocationName = user.locationName,
                        newLocationName = displayName,
                        previousChangeEpochSec = user.lastLocationChangeTime.epochSeconds,
                        fixTimestampEpochSec = fix.timestamp.epochSeconds,
                    ),
                )
            repository.updateLocationMeta(
                id = user.id,
                locationName = displayName,
                lastWaypointId = resolution.waypointId,
                lastLocationChangeTime = changeEpochSec,
            )
        }

        val previousName =
            user.lastWaypointId
                ?.let { prevId -> zones.firstOrNull { it.id == prevId }?.name }
                ?: user.locationName
        when (
            val event =
                WaypointMembershipPolicy.entryExitEvent(
                    EntryExitInput(
                        isSelf = isSelf,
                        previousWaypointId = user.lastWaypointId,
                        currentWaypointId = resolution.waypointId,
                        currentWaypointName = resolution.waypointName ?: displayName,
                        previousWaypointName = previousName,
                        notifyTransitions = notifyTransitions,
                    ),
                )
        ) {
            is EntryExitEvent.Entered -> callbacks.onEntryExit(user, event.waypointName, true)
            is EntryExitEvent.Exited -> callbacks.onEntryExit(user, event.waypointName, false)
            EntryExitEvent.None -> Unit
        }
    }

    // Broad catch is deliberate: Geocoder calls cross IPC/network and must degrade to fallback.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun resolveDisplayName(
        user: User,
        fix: LocationValue,
        resolvedWaypointName: String?,
    ): String {
        if (resolvedWaypointName != null) {
            lastGeocodedByUser.remove(user.id)
            return resolvedWaypointName
        }
        val cached = lastGeocodedByUser[user.id]
        val needsGeocode =
            WaypointMembershipPolicy.shouldGeocode(
                GeocodeCheckInput(
                    resolvedWaypointName = null,
                    currentLocationName = user.locationName,
                    lastGeocodedLat = cached?.lat,
                    lastGeocodedLon = cached?.lon,
                    fixLat = fix.coord.lat,
                    fixLon = fix.coord.lon,
                ),
            )
        if (!needsGeocode) return cached?.label ?: user.locationName
        val fetched =
            try {
                geocode(fix.coord.lat, fix.coord.lon)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        return if (!fetched.isNullOrBlank()) {
            lastGeocodedByUser[user.id] = GeocodedPlace(fix.coord.lat, fix.coord.lon, fetched)
            fetched
        } else {
            lastGeocodedByUser.remove(user.id)
            WaypointMembershipPolicy.UNKNOWN_LOCATION
        }
    }

    private fun selectBatchFix(
        userId: Long,
        isSelf: Boolean,
        acceptedFixes: List<LocationValue>,
        previousLatestByUser: Map<Long, LocationValue>,
    ): LocationValue? {
        val fromBatch =
            acceptedFixes
                .filter { it.userid == userId }
                .maxWithOrNull(compareBy { it.fixStamp() })
        return fromBatch ?: if (isSelf) previousLatestByUser[userId] else null
    }

    /** Process-wide serialization lock, geocode cache, and convenience helpers for [LocationEnricher]. */
    companion object {
        private const val TAG = "FF-Enricher"
        private val reconcileMutex = Mutex()
        private val lastGeocodedByUser = ConcurrentHashMap<Long, GeocodedPlace>()

        /** Builds an enricher backed by the platform [android.location.Geocoder]. */
        fun forContext(context: Context): LocationEnricher {
            val appContext = context.applicationContext
            return LocationEnricher { lat, lon ->
                val address = appContext.fetchAddress(lat, lon)
                address?.featureName ?: address?.thoroughfare
            }
        }

        /**
         * Reconciles all users against the current saved places using the
         * platform geocoder. Failures are logged and never propagate to UI callers.
         */
        @Suppress("TooGenericExceptionCaught")
        suspend fun reconcileAllUsers(
            context: Context,
            repository: FindFamilyRepository,
            deletedWaypointName: String? = null,
        ) {
            try {
                forContext(context).reconcileAllUsers(repository, deletedWaypointName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "waypoint reconciliation failed", e)
            }
        }

        /**
         * Reconciles all users against the current saved places without
         * calling a platform geocoder (used when no [Context] is bound).
         */
        @Suppress("TooGenericExceptionCaught")
        suspend fun reconcileAllUsersWithoutGeocode(
            repository: FindFamilyRepository,
            deletedWaypointName: String? = null,
        ) {
            try {
                LocationEnricher { _, _ -> null }.reconcileAllUsers(repository, deletedWaypointName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "waypoint reconciliation failed", e)
            }
        }

        /** Clears the in-memory geocode reuse cache (tests only). */
        internal fun clearGeocodeCacheForTesting() {
            lastGeocodedByUser.clear()
        }
    }
}

/** Maps a stored [Waypoint] row into the pure [WaypointZone] geometry. */
internal fun Waypoint.toZone(): WaypointZone =
    WaypointZone(
        id = id,
        name = name,
        latitude = coord.lat,
        longitude = coord.lon,
        rangeMeters = range,
    )

/** Maps a list of stored [Waypoint] rows into pure [WaypointZone]s. */
internal fun List<Waypoint>.toZones(): List<WaypointZone> = map { it.toZone() }

/** Maps a [LocationValue] to its [IngestSequencing.FixStamp] at epoch-second storage precision. */
internal fun LocationValue.fixStamp(): IngestSequencing.FixStamp =
    IngestSequencing.FixStamp(
        reportedAtSec = reportedAt.epochSeconds,
        measuredAtSec = timestamp.epochSeconds,
        payloadHash =
            IngestSequencing.payloadHash(
                lat = coord.lat,
                lon = coord.lon,
                speed = speed,
                acc = acc,
                battery = battery,
                sourceName = source.name,
            ),
    )
