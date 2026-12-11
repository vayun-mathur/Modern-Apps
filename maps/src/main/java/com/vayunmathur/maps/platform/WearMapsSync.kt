package com.vayunmathur.maps.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.map.GeoBounds
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.MapGeometry
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.maps.WearManeuver
import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearMapsProtocol
import com.vayunmathur.library.wearlink.maps.WearPosition
import com.vayunmathur.library.wearlink.maps.WearRouteState
import com.vayunmathur.library.wearlink.maps.WearSavedPlace
import com.vayunmathur.maps.data.MapPreferences
import com.vayunmathur.maps.data.MapTileCache
import com.vayunmathur.maps.data.PoiIndex
import com.vayunmathur.maps.data.SavedPlaceStore
import com.vayunmathur.maps.data.inViewport
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.domain.WearRawPoint
import com.vayunmathur.maps.domain.WearRegionHysteresis
import com.vayunmathur.maps.domain.buildWearMapSnapshot
import com.vayunmathur.maps.domain.buildWearRouteState
import com.vayunmathur.maps.domain.selectNearbyWearSavedPlaces
import com.vayunmathur.maps.domain.selectWearNextText
import com.vayunmathur.maps.domain.toWearRawLines
import com.vayunmathur.maps.domain.wearMissingKinds
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlin.math.abs
import kotlin.math.cos

/**
 * Phone side of the Maps wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns): the
 * phone supplies the region, the watch renders it (see
 * [WearMapsProtocol]). Presence is the peer-link Connected state the
 * conduit reports; with the Watch app absent the node reports
 * `NotInstalled`/`Unavailable` and the sync stays idle. Region and
 * route republish on conduit `Connected`.
 *
 * - Location comes from this phone ([FrameworkLocationManager]); the
 *   watch runs no GPS of its own. Location updates start only while the
 *   conduit is `Connected` and `ACCESS_FINE_LOCATION` is granted, and
 *   stop when the link drops so GPS/compass never leak when no watch is
 *   connected. Position publishes are throttled; a fresh region is
 *   extracted only when [WearRegionHysteresis] says the user nears the
 *   snapshot edge (falling back to the persisted last fix before GPS locks).
 * - Region geometry: POIs from the offline index
 *   ([PoiIndex.inViewport]), nearby saved places, and basemap road/path/
 *   water/building linework from `:library:map`'s [MapGeometry] query over
 *   the downloaded `.mamaps` archive. When there is no readable archive
 *   the snapshot names the unsourced kinds in `degraded` (unavailable,
 *   not merely empty) rather than faking them.
 * - Navigation mirrors [NavigationSessionManager]: Navigating publishes
 *   an active [WearRouteState]; Recalculating/Starting preserve the active
 *   overlay; Idle/Arrived/Failed publish the explicit `active=false` clear
 *   once per transition.
 */
object WearMapsSync {
    private const val TAG = "WearMapsSync"

    /**
     * Basemap features per region query. The snapshot's own 48 KB cap
     * degrades further from here; this bounds the native extraction to
     * a few street tiles' worth of linework for a 600 m region.
     */
    private const val GEOMETRY_MAX_FEATURES = 320
    private const val TRIGGER_PUSH_BIND_TIMEOUT_MS = 5_000L
    private const val TRIGGER_PUSH_TOTAL_TIMEOUT_MS = 9_000L
    private const val PERSISTED_FIX_TIMEOUT_MS = 250L
    private const val ROUTE_PUBLISH_THROTTLE_MS = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val publishMutex = Mutex()
    private val locationLock = Any()
    private val positionThrottle = WearPositionThrottle()

    @Volatile
    private var node: WearLinkClientNode? = null
    @Volatile
    private var locationManager: FrameworkLocationManager? = null
    @Volatile
    private var locationStarted = false
    @Volatile
    private var linkConnected = false
    @Volatile
    private var linkStateJob: Job? = null
    @Volatile
    private var navStateJob: Job? = null
    @Volatile
    private var navSessionJob: Job? = null
    @Volatile
    private var lastLocation: GeoPoint? = null
    @Volatile
    private var lastBearingDeg: Int = -1
    @Volatile
    private var lastCenter: GeoPoint? = null
    @Volatile
    private var lastRoutePublishMs = 0L
    @Volatile
    private var lastRouteRef: RouteService.Route? = null
    @Volatile
    private var routeWasActive = false

    fun start(context: Context) {
        // Phone experience only: on a watch the sync/WearLinkBridge side
        // receives the region/route/position instead of publishing them.
        if (FormFactor.isWatch(context)) return
        val appContext = context.applicationContext
        if (node != null) return
        synchronized(this) {
            if (node != null) return
            val listener = object : WearLinkListener {
                override fun onMessage(path: String, body: ByteArray) {
                    if (path == WearMapsProtocol.REQUEST_REGION_PATH) {
                        scope.launch {
                            if (linkConnected) startLocationIfPermitted(appContext)
                            publishRegion(appContext, force = true)
                        }
                    }
                }
            }
            // Conduit appId = first path segment of the maps paths (the
            // ConduitProtocol route key), not the RFCOMM handshake capability.
            val created = WearLinkClientNode(
                appContext,
                ConduitProtocol.routeKey(WearMapsProtocol.REGION_PATH),
                listener,
            )
            node = created
            linkStateJob = scope.launch {
                created.state.collect { linkState ->
                    handleLinkState(appContext, linkState)
                }
            }
            created.start()
            // Always start navigation mirroring regardless of location
            // permission: navigation state still updates and clears cleanly.
            startNavigationMirror(appContext)
        }
    }

    /**
     * Retry starting location updates after the user grants location
     * permission (e.g. from the first-launch permission gate or returning
     * from Settings) when a watch conduit is already connected.
     */
    fun onLocationPermissionGranted(context: Context) {
        if (FormFactor.isWatch(context)) return
        val appContext = context.applicationContext
        if (linkConnected) {
            startLocationIfPermitted(appContext)
        }
    }

    /**
     * Push the region and route now, on request from outside this
     * process's own triggers: the Watch app's scheduled sync-trigger
     * intent (see [com.vayunmathur.maps.sync.ConduitSyncTriggerReceiver]).
     * Awaits conduit binding and completes both publishes before returning
     * so `goAsync()` stays alive until the push lands. Falls back to the
     * persisted last fix when no live fix exists yet. No-op on a watch.
     */
    suspend fun triggerPush(
        context: Context,
        bindTimeoutMs: Long = TRIGGER_PUSH_BIND_TIMEOUT_MS,
    ) {
        if (FormFactor.isWatch(context)) return
        val appContext = context.applicationContext
        start(appContext)
        val activeNode = node ?: return
        if (!activeNode.awaitBound(bindTimeoutMs)) {
            Log.status(TAG, "triggerPush: conduit bind timed out")
            return
        }
        if (linkConnected) {
            startLocationIfPermitted(appContext)
        }
        publishRegion(appContext, force = true)
        publishRoute(appContext, force = true)
    }

    /**
     * Launch [triggerPush] on [WearMapsSync]'s managed IO scope with a hard timeout
     * (under the BroadcastReceiver 10 s ANR ceiling), always invoking [onComplete]
     * in `finally` so `PendingResult.finish()` can never leak.
     */
    fun triggerPushAsync(
        context: Context,
        timeoutMs: Long = TRIGGER_PUSH_TOTAL_TIMEOUT_MS,
        onComplete: () -> Unit,
    ) {
        val appContext = context.applicationContext
        scope.launch {
            try {
                withTimeoutOrNull(timeoutMs) {
                    triggerPush(appContext)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "triggerPushAsync failed", expected)
            } finally {
                onComplete()
            }
        }
    }

    internal suspend fun handleLinkState(appContext: Context, linkState: WearLinkState) {
        val connected = linkState is WearLinkState.Connected
        val wasConnected = linkConnected
        linkConnected = connected
        if (connected) {
            startLocationIfPermitted(appContext)
            if (!wasConnected) {
                positionThrottle.reset()
                publishRegion(appContext, force = true)
                publishRoute(appContext, force = true)
            }
        } else {
            stopLocation()
        }
    }

    internal fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    private fun startLocationIfPermitted(appContext: Context) {
        if (!hasLocationPermission(appContext)) return
        synchronized(locationLock) {
            if (locationStarted) return
            val manager = locationManager ?: FrameworkLocationManager(appContext).also {
                locationManager = it
            }
            val started = runCatching {
                manager.startUpdates(onUpdateReceived = { point, heading, _ ->
                    lastLocation = point
                    if (heading != null) lastBearingDeg = heading.toInt()
                    scope.launch {
                        publishPosition(point)
                        publishRegion(appContext, force = false)
                    }
                })
                true
            }.onFailure {
                Log.status(TAG, "location start failed: ${it.message}")
            }.getOrDefault(false)
            locationStarted = started
        }
    }

    private fun stopLocation() {
        synchronized(locationLock) {
            if (locationStarted || locationManager != null) {
                runCatching { locationManager?.stop() }
                locationStarted = false
            }
        }
        positionThrottle.reset()
    }

    private suspend fun publishPosition(point: GeoPoint) {
        publishMutex.withLock {
            val nowMono = SystemClock.elapsedRealtime()
            val bearing = lastBearingDeg
            if (!positionThrottle.shouldPublish(point, bearing, nowMono)) return
            val position = WearPosition(
                latE7 = (point.latitude * 1e7).toInt(),
                lonE7 = (point.longitude * 1e7).toInt(),
                bearingDeg = bearing,
                atMillis = System.currentTimeMillis(),
            )
            val sent = node?.putData(
                WearMapsProtocol.POSITION_PATH,
                WearMapsProtocol.json.encodeToString(position).encodeToByteArray(),
            ) ?: false
            if (sent) {
                positionThrottle.recordPublished(point, bearing, nowMono)
            }
        }
    }

    /** Extract + publish the region around the last fix (or persisted fix); [force] bypasses hysteresis. */
    suspend fun publishRegion(appContext: Context, force: Boolean) {
        publishMutex.withLock {
            val user = lastLocation ?: persistedLastFix(appContext) ?: return
            val center = lastCenter
            if (!force && center != null &&
                !WearRegionHysteresis.shouldRepublish(
                    WearRegionHysteresis.distanceM(center, user),
                    WearMapsProtocol.REGION_RADIUS_M,
                )
            ) return
            val snapshot = extractRegion(appContext, user)
            val sent = node?.putData(
                WearMapsProtocol.REGION_PATH,
                WearMapsProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            ) ?: false
            if (sent) {
                lastCenter = user
            } else {
                Log.status(TAG, "region not delivered (conduit link not connected)")
            }
        }
    }

    internal suspend fun persistedLastFix(appContext: Context): GeoPoint? {
        val ds = DataStoreUtils.getInstance(appContext)
        val lat = ds.getDouble(MapPreferences.KEY_LAST_LAT)
            ?: withTimeoutOrNull(PERSISTED_FIX_TIMEOUT_MS) {
                ds.doubleFlow(MapPreferences.KEY_LAST_LAT).first()
            }
            ?: return null
        val lon = ds.getDouble(MapPreferences.KEY_LAST_LON)
            ?: withTimeoutOrNull(PERSISTED_FIX_TIMEOUT_MS) {
                ds.doubleFlow(MapPreferences.KEY_LAST_LON).first()
            }
            ?: return null
        if (lat == 0.0 && lon == 0.0) return null
        return GeoPoint(lon, lat)
    }

    /**
     * Region extraction: offline POIs + nearby saved places + basemap geometry
     * from [MapGeometry] over the downloaded archive. Runs on the IO scope:
     * the geometry query does file I/O and never touches the render path.
     * Routes are published separately via [WearMapsProtocol.ROUTE_PATH].
     */
    private suspend fun extractRegion(appContext: Context, center: GeoPoint): WearMapSnapshot {
        val radius = WearMapsProtocol.REGION_RADIUS_M.toDouble()
        val dLat = radius / 110_540.0
        val dLon = radius / (111_320.0 * cos(Math.toRadians(center.latitude)).coerceAtLeast(0.05))
        val bounds = GeoBounds(
            west = center.longitude - dLon, south = center.latitude - dLat,
            east = center.longitude + dLon, north = center.latitude + dLat,
        )
        // No planet downloaded yet (or a partially-written file) reads
        // as a null path here and as unsourced kinds in the result —
        // never as an empty-but-complete map.
        val archiveFile = appContext.getExternalFilesDir(null)
            ?.let { File(it, MapTileCache.BASEMAP_ARCHIVE_FILE) }
            ?.takeIf { it.isFile }
        val geometry = MapGeometry.query(
            archivePath = archiveFile?.absolutePath,
            bounds = bounds,
            maxFeatures = GEOMETRY_MAX_FEATURES,
        )
        val points = runCatching {
            PoiIndex.initialize(appContext)
            PoiIndex.inViewport(
                west = center.longitude - dLon, south = center.latitude - dLat,
                east = center.longitude + dLon, north = center.latitude + dLat,
                cap = 300,
            ).map { WearRawPoint(it.type, it.name, GeoPoint(it.lon, it.lat)) }
        }.getOrDefault(emptyList())
        val savedStore = SavedPlaceStore(DataStoreUtils.getInstance(appContext))
        val allSaved = (savedStore.savedAwait() + savedStore.listsAwait().values.flatten())
            .map { WearSavedPlace(it.name, (it.lat * 1e7).toInt(), (it.lon * 1e7).toInt()) }
        val saved = selectNearbyWearSavedPlaces(allSaved, center, limit = 20)
        return buildWearMapSnapshot(
            center = center,
            generatedAtMillis = System.currentTimeMillis(),
            rawLines = geometry.toWearRawLines(),
            rawPoints = points,
            saved = saved,
            userBearingDeg = lastBearingDeg,
            // degraded = unavailable only: kinds the archive was read
            // for but which simply have no features here are not named.
            missingKinds = geometry.wearMissingKinds(),
            sourceTruncated = geometry.truncated,
        )
    }

    private fun startNavigationMirror(appContext: Context) {
        navStateJob?.cancel()
        navSessionJob?.cancel()
        navStateJob = scope.launch {
            NavigationSessionManager.state.collectLatest {
                publishRoute(appContext, force = false)
            }
        }
        navSessionJob = scope.launch {
            NavigationSessionManager.session.collectLatest {
                publishRoute(appContext, force = true)
            }
        }
    }

    /** Publish the route overlay, or its explicit clear when not navigating. */
    suspend fun publishRoute(appContext: Context, force: Boolean) {
        publishMutex.withLock {
            val navState = NavigationSessionManager.state.value
            val session = NavigationSessionManager.session.value
            val route = session.route
            if (route !== lastRouteRef) {
                lastRouteRef = route
                lastRoutePublishMs = 0L
            }
            val now = System.currentTimeMillis()
            val action = decideWearRouteAction(
                navState = navState,
                hasRoute = route != null,
                routeWasActive = routeWasActive,
                force = force,
                nowMs = now,
                lastRoutePublishMs = lastRoutePublishMs,
                throttleMs = ROUTE_PUBLISH_THROTTLE_MS,
            )
            when (action) {
                WearRoutePublishAction.SKIP -> return
                WearRoutePublishAction.PUBLISH_CLEAR -> {
                    routeWasActive = false
                    lastRoutePublishMs = 0L
                    lastRouteRef = null
                    node?.putData(
                        WearMapsProtocol.ROUTE_PATH,
                        WearMapsProtocol.json.encodeToString(
                            WearRouteState(active = false, generatedAtMillis = now),
                        ).encodeToByteArray(),
                    )
                }
                WearRoutePublishAction.PUBLISH_ACTIVE -> {
                    val navigating = navState as NavigationSessionManager.NavState.Navigating
                    val activeRoute = route ?: return
                    lastRoutePublishMs = now
                    routeWasActive = true
                    val progress = navigating.progress
                    var cumulative = 0.0
                    val maneuvers = activeRoute.step.map { step ->
                        WearManeuver(
                            text = step.navInstruction.instructions,
                            kind = step.navInstruction.maneuver.name,
                            distanceFromStartM = cumulative.toInt(),
                        ).also { cumulative += step.distanceMeters }
                    }
                    val nextText = selectWearNextText(activeRoute.step, progress.currentStepIndex)
                    val state = buildWearRouteState(
                        destinationName = session.destinationName.orEmpty(),
                        polyline = activeRoute.polyline,
                        maneuvers = maneuvers,
                        nextText = nextText,
                        distanceToNextM = progress.distanceToNextManeuver.toInt(),
                        distanceRemainingM = progress.distanceRemaining.toInt(),
                        etaEpochMs = progress.etaEpochMs,
                        generatedAtMillis = now,
                        currentStepIndex = progress.currentStepIndex,
                        currentSegmentIndex = progress.segmentIndex,
                    )
                    node?.putData(
                        WearMapsProtocol.ROUTE_PATH,
                        WearMapsProtocol.json.encodeToString(state).encodeToByteArray(),
                    )
                }
            }
        }
    }

    internal val isLocationStartedForTest: Boolean get() = locationStarted
    internal val isNavMirrorActiveForTest: Boolean get() = navStateJob?.isActive == true

    internal fun resetForTest() {
        synchronized(this) {
            stopLocation()
            locationManager = null
            linkStateJob?.cancel()
            linkStateJob = null
            navStateJob?.cancel()
            navStateJob = null
            navSessionJob?.cancel()
            navSessionJob = null
            node?.stop()
            node = null
            linkConnected = false
            lastLocation = null
            lastBearingDeg = -1
            lastCenter = null
            lastRoutePublishMs = 0L
            lastRouteRef = null
            routeWasActive = false
            positionThrottle.reset()
        }
    }
}

/**
 * Pure throttle policy for watch position updates: publishes immediately on
 * the first fix, then only when at least [minIntervalMs] has elapsed OR the
 * user moved by [minDistanceM] OR compass heading changed by [minHeadingDeltaDeg].
 */
internal class WearPositionThrottle(
    private val minIntervalMs: Long = POSITION_MIN_INTERVAL_MS,
    private val minHeadingDeltaDeg: Int = POSITION_MIN_HEADING_DEG,
    private val minDistanceM: Double = POSITION_MIN_DISTANCE_M,
) {
    private var lastPoint: GeoPoint? = null
    private var lastBearingDeg: Int = -1
    private var lastPublishedMs: Long = Long.MIN_VALUE

    fun shouldPublish(point: GeoPoint, bearingDeg: Int, nowMs: Long): Boolean {
        val prevPoint = lastPoint ?: return true
        val elapsed = nowMs - lastPublishedMs
        if (elapsed >= minIntervalMs || elapsed < 0L) return true
        if (WearRegionHysteresis.distanceM(prevPoint, point) >= minDistanceM) return true
        if (bearingDeltaDeg(lastBearingDeg, bearingDeg) >= minHeadingDeltaDeg) return true
        return false
    }

    fun recordPublished(point: GeoPoint, bearingDeg: Int, nowMs: Long) {
        lastPoint = point
        lastBearingDeg = bearingDeg
        lastPublishedMs = nowMs
    }

    fun reset() {
        lastPoint = null
        lastBearingDeg = -1
        lastPublishedMs = Long.MIN_VALUE
    }

    companion object {
        const val POSITION_MIN_INTERVAL_MS = 1_500L
        const val POSITION_MIN_HEADING_DEG = 5
        const val POSITION_MIN_DISTANCE_M = 5.0

        internal fun bearingDeltaDeg(previous: Int, current: Int): Int {
            if (previous < 0 && current < 0) return 0
            if (previous < 0 || current < 0) return 180
            val raw = abs(current - previous) % 360
            return if (raw > 180) 360 - raw else raw
        }
    }
}

/** Pure decision for [WearMapsSync.publishRoute]: active publish, clear, or skip. */
internal enum class WearRoutePublishAction { PUBLISH_ACTIVE, PUBLISH_CLEAR, SKIP }

internal fun decideWearRouteAction(
    navState: NavigationSessionManager.NavState,
    hasRoute: Boolean,
    routeWasActive: Boolean,
    force: Boolean,
    nowMs: Long,
    lastRoutePublishMs: Long,
    throttleMs: Long = 5_000L,
): WearRoutePublishAction = when (navState) {
    is NavigationSessionManager.NavState.Navigating -> {
        if (!hasRoute) {
            WearRoutePublishAction.SKIP
        } else if (!force && lastRoutePublishMs > 0L && nowMs - lastRoutePublishMs < throttleMs) {
            WearRoutePublishAction.SKIP
        } else {
            WearRoutePublishAction.PUBLISH_ACTIVE
        }
    }
    NavigationSessionManager.NavState.Recalculating,
    NavigationSessionManager.NavState.Starting,
    -> WearRoutePublishAction.SKIP
    NavigationSessionManager.NavState.Idle,
    NavigationSessionManager.NavState.Arrived,
    is NavigationSessionManager.NavState.Failed,
    -> {
        if (routeWasActive || (force && navState is NavigationSessionManager.NavState.Idle)) {
            WearRoutePublishAction.PUBLISH_CLEAR
        } else {
            WearRoutePublishAction.SKIP
        }
    }
}
