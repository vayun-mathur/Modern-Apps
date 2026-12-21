package com.vayunmathur.findfamily.platform

import android.os.SystemClock
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.UserKind
import com.vayunmathur.findfamily.domain.FixPolicy
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.sync.PoweredOffReporting
import com.vayunmathur.findfamily.sync.TrackerReporting
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.time.Clock

private const val TAG_TRACKER = "FF-Tracker"
private const val REPORT_SIGHTING_UNRESOLVED =
    "reportSighting returned false (epoch id unresolved or socket down)"

/**
 * Finder path: subscribes to DEV_BUILD tracker beacons and uploads sealed
 * sightings stamped with this device's current fix when accurate enough.
 */
@Suppress("TooGenericExceptionCaught")
internal fun LocationTrackingService.startTrackerScanner() {
    if (trackerScanJob?.isActive == true) return
    trackerScanJob =
        serviceScope.launch {
            try {
                TrackerBeaconScanner(this@startTrackerScanner).sightings().collect { sighting ->
                    val loc = lastKnownLocation
                    if (loc == null) {
                        Log.status(TAG_TRACKER, "sighting dropped: no location fix yet")
                        return@collect
                    }
                    if (!FixPolicy.isAcceptableFix(loc.latitude, loc.longitude, loc.accuracy.toDouble())) {
                        Log.status(
                            TAG_TRACKER,
                            "sighting dropped: accuracy ${loc.accuracy}m > ${MAX_FIX_ACCURACY_METERS}m",
                        )
                        return@collect
                    }
                    val lv =
                        LocationValue(
                            userid = Networking.userid,
                            coord = Coord(loc.latitude, loc.longitude),
                            speed = 0f,
                            acc = loc.accuracy,
                            timestamp = Clock.System.now(),
                            battery = engine.batteryPercent(),
                        )
                    try {
                        val sent = TrackerReporting.reportSighting(sighting, lv)
                        if (!sent) Log.status(TAG_TRACKER, REPORT_SIGHTING_UNRESOLVED)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.status(TAG_TRACKER, "reportSighting failed", e)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG_TRACKER, "tracker scan collect failed", e)
            }
        }
}

/**
 * Owner path: registers owned DEV_BUILD trackers and drains their crowd reports
 * through [LocationInboundPipeline.processIncomingLocations].
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun LocationTrackingService.pollTrackerReports() {
    val store = trackerStore ?: return
    val trackers =
        try {
            repository.getAllUsers().filter { it.kind == UserKind.TRACKER }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    if (trackers.isEmpty()) return
    val locs = ArrayList<LocationValue>()
    for (tracker in trackers) {
        try {
            TrackerReporting.registerTracker(tracker, store)
            locs += TrackerReporting.fetchTrackerLocations(tracker, store)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG_TRACKER, "tracker poll failed for ${tracker.id.toULong()}", e)
        }
    }
    if (locs.isNotEmpty()) {
        inbound.processIncomingLocations(locs)
    }
}

/**
 * Finder path for powered-off devices (available on all builds): scans BLE
 * beacons and uploads anonymous sightings without leaking the finder's battery.
 */
@Suppress("TooGenericExceptionCaught")
internal fun LocationTrackingService.startPoweredOffScanner() {
    if (poweredOffScanJob?.isActive == true) return
    poweredOffScanJob =
        serviceScope.launch {
            LocationServiceController
                .crowdFindingEnabledFlow(this@startPoweredOffScanner)
                .collectLatest { enabled ->
                    if (!enabled) return@collectLatest
                    try {
                        PoweredOffScanner(this@startPoweredOffScanner).sightings().collect { sighting ->
                            val loc = lastKnownLocation
                            if (loc == null) {
                                Log.status(
                                    LocationTrackingService.TAG_POWERED_OFF,
                                    "sighting dropped: no location fix yet",
                                )
                                return@collect
                            }
                            if (!FixPolicy.isAcceptableFix(loc.latitude, loc.longitude, loc.accuracy.toDouble())) {
                                Log.status(
                                    LocationTrackingService.TAG_POWERED_OFF,
                                    "sighting dropped: accuracy ${loc.accuracy}m > ${MAX_FIX_ACCURACY_METERS}m",
                                )
                                return@collect
                            }
                            val lv =
                                LocationValue(
                                    userid = Networking.userid,
                                    coord = Coord(loc.latitude, loc.longitude),
                                    speed = 0f,
                                    acc = loc.accuracy,
                                    timestamp = Clock.System.now(),
                                    battery = 0f,
                                )
                            try {
                                PoweredOffReporting.reportSighting(sighting, lv)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.status(LocationTrackingService.TAG_POWERED_OFF, "reportSighting failed", e)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.status(LocationTrackingService.TAG_POWERED_OFF, "powered-off scan collect failed", e)
                    }
                }
        }
}

/**
 * Owner path for powered-off devices: rate-limited drain of peer sightings
 * fed into [LocationInboundPipeline.processIncomingLocations].
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun LocationTrackingService.pollPoweredOffSightings() {
    val store = poweredOffKeys ?: return
    if (!Networking.liveConnected) return
    val now = SystemClock.elapsedRealtime()
    if (lastPoweredOffPollMs > 0L &&
        now - lastPoweredOffPollMs < LocationTrackingService.POWERED_OFF_POLL_INTERVAL_MS
    ) {
        return
    }
    lastPoweredOffPollMs = now.coerceAtLeast(1L)
    val users =
        try {
            repository.getAllUsers()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    val locs = ArrayList<LocationValue>()
    for (user in users) {
        if (!store.canRead(user.id)) continue
        try {
            locs += PoweredOffReporting.fetchSightings(user.id, store)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(LocationTrackingService.TAG_POWERED_OFF, "fetchSightings failed", e)
        }
    }
    if (locs.isNotEmpty()) {
        Log.status(LocationTrackingService.TAG_POWERED_OFF, "retrieved ${locs.size} network sighting(s)")
        inbound.processIncomingLocations(locs)
    }
}
