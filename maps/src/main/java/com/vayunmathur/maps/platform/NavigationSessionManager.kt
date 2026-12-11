package com.vayunmathur.maps.platform
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.data.OfflineRouterRoadRoutes
import com.vayunmathur.maps.domain.NavigationProgress
import com.vayunmathur.maps.domain.PolylineIndex
import com.vayunmathur.maps.domain.deriveProgress
import com.vayunmathur.maps.service.NavigationService

import java.util.concurrent.atomic.AtomicBoolean
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import com.vayunmathur.library.log.Log
import androidx.core.content.ContextCompat
import com.vayunmathur.maps.R
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.domain.RouteService.TravelMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.vayunmathur.library.map.GeoPoint

/**
 * Process-global state machine for an in-progress navigation session.
 *
 * Mirrors the pattern used by `findfamily/.../UwbSessionManager`: a singleton
 * `object` owns the entire lifecycle, exposes a [StateFlow] for any observer
 * (UI, foreground service notification), and is fed by [NavigationService]
 * which keeps the process alive while the user navigates.
 *
 * Why a singleton (not a ViewModel-scoped owner): the user expects driving
 * navigation to continue when the app is backgrounded or the screen turns off
 * (foreground service requirement), and to survive activity recreation
 * (rotation, system-initiated kills). A ViewModel can't do either.
 */
object NavigationSessionManager {

    private const val TAG = "NavSession"

    /** Distance (m) off the polyline before we start considering "off-route". */
    private const val OFF_ROUTE_THRESHOLD_M = 50.0

    /** How long we must remain off-route before auto-recalculating (ms). */
    private const val OFF_ROUTE_DEBOUNCE_MS = 5_000L

    /** Minimum gap between consecutive recalc attempts (ms). */
    private const val RECALC_COOLDOWN_MS = 15_000L

    /** Distance (m) below which we consider the user "arrived". */
    private const val ARRIVAL_RADIUS_M = 30.0

    /** Speed (m/s) above which we trust GPS course-over-ground for bearing. */
    private const val GPS_COURSE_MIN_SPEED_MPS = 1.0f

    /** Fastest fix cadence asked of either provider. */
    private const val LOCATION_MIN_TIME_MS = 1000L
    /** No distance floor: the off-route policy filters, not the OS. */
    private const val LOCATION_MIN_DISTANCE_M = 0f
    /** Full compass circle (degrees), for normalising the fused bearing. */
    private const val FULL_CIRCLE_DEG = 360f
    /** Max recalculation attempts before the session fails. */
    private const val MAX_RECALC_ATTEMPTS = 3

    /** UI / notification state for the navigation session. */
    sealed interface NavState {
        /** Singleton holding idle state and operations. */
        data object Idle : NavState
        /** Singleton holding starting state and operations. */
        data object Starting : NavState
        /** Immutable value describing navigating; carries progress. */
        data class Navigating(val progress: NavigationProgress) : NavState
        /** Singleton holding recalculating state and operations. */
        data object Recalculating : NavState
        /** Singleton holding arrived state and operations. */
        data object Arrived : NavState
        /** Immutable value describing failed; carries reason. */
        data class Failed(val reason: String) : NavState
    }

    private val _state: MutableStateFlow<NavState> = MutableStateFlow(NavState.Idle)
    val state: StateFlow<NavState> = _state.asStateFlow()

    /**
     * What is being navigated, as opposed to how it is going.
     *
     * Deliberately a sibling of [NavState] rather than fields on its variants: route, mode and
     * destination are orthogonal to the state machine, so folding them in would make every
     * transition re-copy them — and a transition that forgets to is exactly the bug this fixes.
     *
     * A [StateFlow] because these were plain `@Volatile var`s read straight from composition,
     * which Compose cannot observe. A post-recalculation route swap therefore did not
     * recompose, and the UI kept drawing the OLD route's steps against the new progress.
     *
     * No Compose or lifecycle dependency, so the process-global lifetime this object
     * deliberately has is unchanged, and it stays safe to read from the background service.
     */
    data class NavSession(
        val route: RouteService.Route? = null,
        val travelMode: TravelMode? = null,
        val destinationName: String? = null,
    )

    private val _session = MutableStateFlow(NavSession())
    val session: StateFlow<NavSession> = _session.asStateFlow()

    /** Travel mode for the active session (or last session). Used by UI/notification. */
    @Deprecated("Read session.value.travelMode, or collect session for a snapshot-correct read.")
    val travelMode: TravelMode? get() = _session.value.travelMode

    /** Human-readable destination shown in the notification. */
    @Deprecated("Read session.value.destinationName, or collect session.")
    val destinationName: String? get() = _session.value.destinationName

    /** The active route (snapshot used by UI for step list / polyline split). */
    @Deprecated("Read session.value.route, or collect session.")
    val currentRoute: RouteService.Route? get() = _session.value.route

    private val initialized = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var appContext: Context

    private val stateLock = Any()
    @Volatile private var polylineIndex: PolylineIndex? = null
    @Volatile private var destination: GeoPoint? = null
    private var lastSegmentIndex: Int = 0
    private var offRouteSinceMs: Long? = null
    private var lastRecalcMs: Long = 0L
    private var recalcAttempts: Int = 0
    private var locationJob: Job? = null
    private var recalcJob: Job? = null

    // Location/compass source. We don't reuse FrameworkLocationManager because
    // navigation needs the raw Location for speed-based bearing selection,
    // which FrameworkLocationManager doesn't expose.
    private var locationManager: LocationManager? = null
    private var sensorManager: SensorManager? = null
    private var registeredLocationListener: LocationListener? = null
    private var registeredSensorListener: SensorEventListener? = null

    /** Compass-derived heading (from sensor fusion). */
    @Volatile private var compassBearing: Float = 0f

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        Log.status(TAG, "init")
    }

    /**
     * Begin navigating along [route] in [mode]. [destination] is used for
     * off-route recalculation. [destinationLabel] populates the notification.
     */
    fun start(
        route: RouteService.Route,
        mode: TravelMode,
        destination: GeoPoint,
        destinationLabel: String,
    ) {
        if (!initialized.get()) {
            Log.status(TAG, "start() called before init()")
            return
        }
        if (_state.value !is NavState.Idle && _state.value !is NavState.Failed) {
            Log.status(TAG, "start() called while already in state ${_state.value}; ignoring")
            return
        }
        Log.status(
            TAG,
            "start(mode=$mode, label=$destinationLabel, " +
                "steps=${route.step.size}, dist=${route.distanceMeters})",
        )
        // One emission, so an observer never sees a route from this session paired with a
        // destination from the last one.
        synchronized(stateLock) {
            _session.value = NavSession(route = route, travelMode = mode, destinationName = destinationLabel)
            this.destination = destination
            polylineIndex = PolylineIndex(route)
            lastSegmentIndex = 0
            offRouteSinceMs = null
            recalcAttempts = 0
            _state.value = NavState.Starting
        }
        startLocationCollection()
    }

    /** End the navigation session. Cancels jobs, stops location, resets state. */
    fun stop() {
        Log.status(TAG, "stop")
        locationJob?.cancel()
        locationJob = null
        recalcJob?.cancel()
        recalcJob = null
        stopLocationCollection()
        // Drop TTS bookkeeping so a follow-up start() doesn't suppress
        // threshold cues whose stepIndex happens to collide with the old
        // route's. NavigationService.shutdown() also fully tears down TTS
        // when the service is destroyed; this is the in-process equivalent
        // for stop-without-service-teardown paths.
        NavigationTts.reset()
        synchronized(stateLock) {
            polylineIndex = null
            _session.value = NavSession()
            destination = null
            lastSegmentIndex = 0
            offRouteSinceMs = null
            recalcAttempts = 0
            _state.value = NavState.Idle
        }
    }

    // ----------------------------------------------------------------
    // Location / sensor wiring
    // ----------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startLocationCollection() {
        // Hard gate on ACCESS_FINE_LOCATION — without it requestLocationUpdates
        // throws SecurityException.
        if (ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = NavState.Failed(appContext.getString(R.string.nav_error_no_location))
            return
        }

        stopLocationCollection()

        val lm = locationManager
            ?: (appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.also {
                locationManager = it
            }
        if (lm == null) {
            _state.value = NavState.Failed(appContext.getString(R.string.nav_error_no_location))
            return
        }
        val sm = sensorManager
            ?: (appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.also {
                sensorManager = it
            }

        registerLocationUpdates(lm)
        if (sm != null) registerCompassSensors(sm)

        // Seed an initial fix from the last known location so the UI doesn't
        // sit on Starting until the next GPS tick.
        runCatching {
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            last?.let { handleLocation(it) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerLocationUpdates(lm: LocationManager) {
        val locListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                handleLocation(location)
            }
            // Required by old LocationListener interface: status callbacks are
            // no longer delivered on API 29+.
            @Deprecated("Unused; kept for the old LocationListener interface.")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        registeredLocationListener = locListener
        val mainLooper = android.os.Looper.getMainLooper()
        runCatching {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    LOCATION_MIN_TIME_MS,
                    LOCATION_MIN_DISTANCE_M,
                    locListener,
                    mainLooper,
                )
            }
        }.onFailure { Log.error(TAG, "GPS requestLocationUpdates failed", it) }
        runCatching {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    LOCATION_MIN_TIME_MS,
                    LOCATION_MIN_DISTANCE_M,
                    locListener,
                    mainLooper,
                )
            }
        }.onFailure { Log.error(TAG, "Network requestLocationUpdates failed", it) }
    }

    private fun registerCompassSensors(sm: SensorManager) {
        // Compass fusion for the stationary case (start-of-route, traffic stop).
        val sensorListener = object : SensorEventListener {
            private val accel = FloatArray(3)
            private val mag = FloatArray(3)
            private val rot = FloatArray(9)
            private val angles = FloatArray(3)
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 3) return
                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> event.values.copyInto(accel, endIndex = 3)
                    Sensor.TYPE_MAGNETIC_FIELD -> event.values.copyInto(mag, endIndex = 3)
                }
                if (SensorManager.getRotationMatrix(rot, null, accel, mag)) {
                    SensorManager.getOrientation(rot, angles)
                    val az = Math.toDegrees(angles[0].toDouble()).toFloat()
                    if (az.isFinite()) compassBearing = (az + FULL_CIRCLE_DEG) % FULL_CIRCLE_DEG
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        registeredSensorListener = sensorListener
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.also {
            sm.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
        sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.also {
            sm.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun stopLocationCollection() {
        registeredLocationListener?.let { listener ->
            runCatching { locationManager?.removeUpdates(listener) }
        }
        registeredLocationListener = null
        registeredSensorListener?.let { listener ->
            runCatching { sensorManager?.unregisterListener(listener) }
        }
        registeredSensorListener = null
    }

    // ----------------------------------------------------------------
    // Per-fix processing
    // ----------------------------------------------------------------

    private fun handleLocation(location: Location) {
        if (!location.latitude.isFinite() || !location.longitude.isFinite()) return
        val position = GeoPoint(longitude = location.longitude, latitude = location.latitude)
        val bearing = chooseBearing(location)
        val speedMps = if (location.hasSpeed() && location.speed.isFinite()) location.speed else 0f

        var arrived = false
        var recalcFrom: GeoPoint? = null
        synchronized(stateLock) {
            if (_state.value is NavState.Arrived || _state.value is NavState.Failed ||
                _state.value is NavState.Idle
            ) return
            val index = polylineIndex ?: return
            val snap = index.snap(position, lastSegmentIndex)
            lastSegmentIndex = snap.segmentIndex
            val progress = index.deriveProgress(snap, courseOverGround = bearing, speedMps = speedMps)

            if (progress.distanceRemaining <= ARRIVAL_RADIUS_M) {
                _state.value = NavState.Arrived
                arrived = true
                return@synchronized
            }

            val now = System.currentTimeMillis()
            if (_session.value.travelMode != TravelMode.TRANSIT && snap.distanceOffRoute > OFF_ROUTE_THRESHOLD_M) {
                val since = offRouteSinceMs ?: now.also { offRouteSinceMs = it }
                val canRecalc = (now - lastRecalcMs) >= RECALC_COOLDOWN_MS && recalcAttempts < MAX_RECALC_ATTEMPTS
                if (now - since >= OFF_ROUTE_DEBOUNCE_MS && canRecalc && _state.value !is NavState.Recalculating) {
                    recalcFrom = position
                    return@synchronized
                }
            } else {
                offRouteSinceMs = null
            }

            _state.value = NavState.Navigating(progress)
        }
        if (arrived) {
            stopLocationCollection()
        } else {
            recalcFrom?.let { triggerRecalculate(it) }
        }
    }

    private fun chooseBearing(location: Location): Float = when {
        location.hasBearing() && location.bearing.isFinite() &&
            location.hasSpeed() && location.speed.isFinite() && location.speed >= GPS_COURSE_MIN_SPEED_MPS ->
            location.bearing
        else -> compassBearing
    }

    // ----------------------------------------------------------------
    // Off-route recalculation
    // ----------------------------------------------------------------

    private fun triggerRecalculate(from: GeoPoint) {
        val dest: GeoPoint
        val mode: TravelMode
        val destName: String
        val attempt: Int
        synchronized(stateLock) {
            dest = destination ?: return
            mode = _session.value.travelMode ?: return
            destName = _session.value.destinationName ?: "Destination"
            _state.value = NavState.Recalculating
            recalcAttempts++
            attempt = recalcAttempts
            lastRecalcMs = System.currentTimeMillis()
        }
        Log.status(TAG, "off-route; recalculating from $from to $dest (attempt $attempt)")
        recalcJob?.cancel()
        recalcJob = scope.launch {
            val newRoute = try {
                val fromFeature = SpecificFeature.GenericPlace("From", null, null, null, from)
                val toFeature = SpecificFeature.GenericPlace(destName, null, null, null, dest)
                val routeFeature = SpecificFeature.Route(listOf(fromFeature, toFeature))
                OfflineRouterRoadRoutes.getRouteMulti(appContext, routeFeature, from, mode)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "recalc error", expected)
                null
            }
            applyRecalcResult(newRoute)
        }
    }

    private fun applyRecalcResult(newRoute: RouteService.Route?) {
        var applied = false
        var failed = false
        synchronized(stateLock) {
            if (_state.value is NavState.Idle || _state.value is NavState.Arrived ||
                _state.value is NavState.Failed
            ) {
                return@synchronized
            }
            if (newRoute == null) {
                Log.status(TAG, "recalc failed")
                if (recalcAttempts >= MAX_RECALC_ATTEMPTS) {
                    _state.value = NavState.Failed(appContext.getString(R.string.nav_error_recalc_failed))
                    failed = true
                } else {
                    offRouteSinceMs = null
                }
                return@synchronized
            }
            _session.value = _session.value.copy(route = newRoute)
            polylineIndex = PolylineIndex(newRoute)
            lastSegmentIndex = 0
            offRouteSinceMs = null
            recalcAttempts = 0
            applied = true
        }
        if (failed) {
            stopLocationCollection()
        } else if (applied && newRoute != null) {
            NavigationTts.reset()
            Log.status(TAG, "recalc succeeded; new route ${newRoute.distanceMeters}m / ${newRoute.step.size} steps")
        }
    }
}
