package com.vayunmathur.findfamily.platform

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.CancellationSignal
import android.os.PowerManager
import android.os.SystemClock
import com.vayunmathur.findfamily.domain.FixCandidate
import com.vayunmathur.findfamily.domain.FixPolicy
import com.vayunmathur.findfamily.domain.FixSample
import com.vayunmathur.findfamily.domain.ForcedFixPolicy
import com.vayunmathur.findfamily.domain.ForcedFixReason
import com.vayunmathur.findfamily.domain.GpsAssistState
import com.vayunmathur.findfamily.domain.LocationProviderPolicy
import com.vayunmathur.findfamily.domain.MotionTransition
import com.vayunmathur.findfamily.domain.MovementDetector
import com.vayunmathur.findfamily.domain.NoShowPolicy
import com.vayunmathur.findfamily.domain.ProviderPlanInput
import com.vayunmathur.findfamily.domain.ProviderRequest
import com.vayunmathur.findfamily.domain.WifiAnchor
import com.vayunmathur.findfamily.domain.WifiAnchorPolicy
import com.vayunmathur.findfamily.domain.WifiAnchorVerdict
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.math.sqrt

private const val TAG_ENGINE = "FF-LocationEngine"
private const val TAG_MOTION = "FF-Motion"
private const val TAG_FIX_CEILING = "FF-FixCeiling"
private const val NANOS_PER_MILLI = 1_000_000L
private const val FORCED_FIX_PUBLISH_MARGIN_MS = 30_000L
private const val MAX_BATTERY_PERCENT = 100

/** Low-power NETWORK interval on battery (still mode). */
internal const val LOW_POWER_INTERVAL_MS: Long = LocationProviderPolicy.STILL_NETWORK_INTERVAL_MS

/** Low-power NETWORK interval in power-save mode (still mode). */
internal const val LOW_POWER_INTERVAL_POWER_SAVE_MS: Long =
    LocationProviderPolicy.STILL_NETWORK_INTERVAL_POWER_SAVE_MS

/** Maximum accuracy radius (meters) a fix may carry for display or publishing. */
internal val MAX_FIX_ACCURACY_METERS: Float
    get() = FixPolicy.MAX_FIX_ACCURACY_METERS.toFloat()

/** Partial wake-lock backstop for one forced current-location request plus publish. */
internal const val FORCED_FIX_WAKE_LOCK_TIMEOUT_MS: Long =
    ForcedFixPolicy.NETWORK_TIMEOUT_MS + ForcedFixPolicy.GPS_TIMEOUT_MS + FORCED_FIX_PUBLISH_MARGIN_MS

/** Supplies one current fix from a provider, or null on timeout or failure. */
internal fun interface CurrentLocationSource {
    suspend fun current(
        provider: String,
        timeoutMs: Long,
    ): Location?
}

/** [CurrentLocationSource] backed by `LocationManager.getCurrentLocation` (API 30+). */
internal class PlatformCurrentLocationSource(
    private val locationManager: LocationManager,
    private val executor: Executor,
) : CurrentLocationSource {
    override suspend fun current(
        provider: String,
        timeoutMs: Long,
    ): Location? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    locationManager.getCurrentLocation(provider, signal, executor) { location ->
                        if (continuation.isActive) continuation.resume(location)
                    }
                } catch (_: SecurityException) {
                    if (continuation.isActive) continuation.resume(null)
                } catch (_: IllegalArgumentException) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
}

/** Reduces a platform [Location] to the pure [FixSample] consumed by [MovementDetector]. */
internal fun Location.toFixSample(): FixSample =
    FixSample(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy.toDouble() else null,
        speedMps = if (hasSpeed()) speed.toDouble() else null,
        speedAccuracyMps = if (hasSpeedAccuracy()) speedAccuracyMetersPerSecond.toDouble() else null,
        elapsedMs = elapsedRealtimeNanos / NANOS_PER_MILLI,
    )

/** Reduces a platform [Location] to a pure [FixCandidate], or null when accuracy is missing. */
internal fun Location.toFixCandidate(): FixCandidate? {
    if (!hasAccuracy()) return null
    val acc = accuracy.toDouble()
    if (!acc.isFinite()) return null
    return FixCandidate(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = acc,
        elapsedRealtimeNanos = elapsedRealtimeNanos,
    )
}

/**
 * Android platform engine for acquiring this device's own location fixes.
 *
 * Bridges pure domain policies ([FixPolicy], [MovementDetector],
 * [WifiAnchorPolicy], [LocationProviderPolicy], [ForcedFixPolicy]) to Android's
 * [LocationManager], [SensorManager], [PowerManager], [BatteryManager], and
 * [WifiBssidMonitor]:
 * - Reconciles at most one listener per provider (`NETWORK`, `GPS`, `PASSIVE`)
 *   against [LocationProviderPolicy.plan] — never overlapping active and
 *   low-power network requests, and adapting immediately to power-save or
 *   provider toggles on every tick.
 * - Evaluates GPS no-lock assist directly on network fixes and ticks, removing
 *   the need for a separate polling watchdog coroutine.
 * - Routes every fix (including coarse ones) to [MovementDetector] before
 *   applying [FixPolicy.shouldAcceptFix] for [lastKnownLocation].
 * - Runs one-shot forced fixes under a bounded partial wake lock when due
 *   (staleness interval or 15-minute active-check ceiling).
 */
internal class LocationAcquisitionEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val sensorListener: SensorEventListener,
    private val onAcceptedFix: (Location) -> Unit,
    private val onForcedFixDisplayable: suspend () -> Unit,
) {
    val motion = MovementDetector()
    val wifiAnchor = WifiAnchorPolicy()
    val isMoving: Boolean get() = motion.isMoving

    @Volatile
    var lastKnownLocation: Location? = null

    @Volatile
    var lastForcedFixAttemptMs: Long? = null

    @Volatile
    var fixCeilingEnabled: Boolean = false

    var currentLocationSourceOverride: CurrentLocationSource? = null

    lateinit var locationManager: LocationManager
    lateinit var powerManager: PowerManager
    lateinit var batteryManager: BatteryManager

    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var significantMotionSensor: Sensor? = null
    private var sensorsStarted = false
    private var accelerometerRegistered = false
    private var wifiBssidMonitor: WifiBssidMonitor? = null

    private var currentNetworkRequest: ProviderRequest? = null
    private var currentGpsRequest: ProviderRequest? = null
    var passiveRequested: Boolean = false
        private set

    val lowPowerIntervalMs: Long
        get() = currentNetworkRequest?.takeIf { it.minDistanceMeters > 0f }?.intervalMs ?: 0L

    private var lastNetworkFixElapsedMs: Long = 0L
    private var lastNetworkFixAccuracyMeters: Double? = null
    private var networkRequestElapsedMs: Long = 0L

    var forcedFixJob: Job? = null
        private set
    private var forcedFixWakeLock: PowerManager.WakeLock? = null

    private val triggerEventListener =
        object : TriggerEventListener() {
            override fun onTrigger(event: TriggerEvent?) {
                scope.launch(Dispatchers.Main) { startMovingNow() }
            }
        }

    private val networkListener =
        LocationListener { location ->
            val nowMs = SystemClock.elapsedRealtime()
            lastNetworkFixElapsedMs = nowMs
            lastNetworkFixAccuracyMeters = ingestLocationFix(location)
            reconcileProviders(nowMs)
        }

    private val gpsListener =
        LocationListener { location ->
            onLocationFix(location)
        }

    val passiveListener =
        LocationListener { location ->
            onLocationFix(location)
        }

    /** Binds system services, starts motion sensors, and runs the initial tick. Main thread. */
    fun start() {
        if (sensorsStarted) return
        sensorsStarted = true
        batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensorManager = sm
        accelerometer = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        significantMotionSensor = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)

        if (significantMotionSensor != null) {
            significantMotionSensor?.let { sm.requestTriggerSensor(triggerEventListener, it) }
        } else {
            registerAccelerometer()
        }
        wifiBssidMonitor =
            WifiBssidMonitor(context) { bssid ->
                wifiAnchor.setConnectedBssid(bssid)
            }.also { it.start() }
        tick()
    }

    /** Releases sensors, Wi-Fi BSSID callback, location listeners, in-flight forced fix, and wake lock. */
    fun stop() {
        wifiBssidMonitor?.stop()
        wifiBssidMonitor = null
        wifiAnchor.setConnectedBssid(null)
        sensorManager?.let { sm ->
            sm.unregisterListener(sensorListener)
            significantMotionSensor?.let { sm.cancelTriggerSensor(triggerEventListener, it) }
        }
        accelerometerRegistered = false
        sensorsStarted = false
        if (::locationManager.isInitialized) {
            runCatching { locationManager.removeUpdates(networkListener) }
            runCatching { locationManager.removeUpdates(gpsListener) }
            runCatching { locationManager.removeUpdates(passiveListener) }
        }
        currentNetworkRequest = null
        currentGpsRequest = null
        passiveRequested = false
        forcedFixJob?.cancel()
        forcedFixJob = null
        if (forcedFixWakeLock?.isHeld == true) {
            runCatching { forcedFixWakeLock?.release() }
        }
    }

    /** Marks the device moving immediately (e.g. significant motion trigger or cold start). Main thread. */
    fun startMovingNow() {
        val nowMs = SystemClock.elapsedRealtime()
        motion.markMoving(nowMs)
        registerAccelerometer()
        reconcileProviders(nowMs)
    }

    /** Feeds one accelerometer event into [MovementDetector]. Main thread. */
    fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_LINEAR_ACCELERATION) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val accel = sqrt(x * x + y * y + z * z)
        applyMotionTransition(motion.onAcceleration(accel, SystemClock.elapsedRealtime()))
    }

    /** Updates the active Wi-Fi AP BSSID feeding [wifiAnchor]. Main thread. */
    fun onWifiBssidChanged(bssid: String?) {
        wifiAnchor.setConnectedBssid(bssid)
    }

    /** Single intake for every fix from every provider and forced-fix probe. Main thread. */
    fun onLocationFix(location: Location) {
        ingestLocationFix(location)
    }

    /**
     * Runs [wifiAnchor] drift suppression, [MovementDetector], and [FixPolicy]
     * selection for [location], returning the effective accuracy (meters) after
     * any stationary Wi-Fi anchor clamping. Main thread.
     */
    private fun ingestLocationFix(location: Location): Double? {
        val nowMs = SystemClock.elapsedRealtime()
        val rawSample = location.toFixSample()
        return when (val verdict = wifiAnchor.filter(rawSample, nowMs)) {
            WifiAnchorVerdict.PassThrough -> {
                val transition = motion.onFix(rawSample, nowMs)
                val accepted = recordFix(location)
                applyMotionTransition(transition)
                if (accepted) onAcceptedFix(location)
                if (location.hasAccuracy()) location.accuracy.toDouble() else null
            }
            is WifiAnchorVerdict.Suppressed -> {
                val anchor = verdict.anchor
                val clampedSample =
                    FixSample(
                        latitude = anchor.latitude,
                        longitude = anchor.longitude,
                        accuracyMeters = anchor.accuracyMeters,
                        speedMps = 0.0,
                        speedAccuracyMps = 0.0,
                        elapsedMs = rawSample.elapsedMs,
                    )
                val transition = motion.onFix(clampedSample, nowMs)
                val accepted = maybeAcceptSuppressedFix(location, anchor)
                applyMotionTransition(transition)
                if (accepted) lastKnownLocation?.let { onAcceptedFix(it) }
                anchor.accuracyMeters
            }
        }
    }

    private fun maybeAcceptSuppressedFix(
        rawLocation: Location,
        anchor: WifiAnchor,
    ): Boolean {
        val heldCandidate = lastKnownLocation?.toFixCandidate()
        val needsAnchorUpdate =
            if (heldCandidate == null) {
                true
            } else {
                val distFromAnchor =
                    NoShowPolicy.haversineMeters(
                        heldCandidate.latitude,
                        heldCandidate.longitude,
                        anchor.latitude,
                        anchor.longitude,
                    )
                val ageNanos = rawLocation.elapsedRealtimeNanos - heldCandidate.elapsedRealtimeNanos
                distFromAnchor > WifiAnchorPolicy.INDOOR_JITTER_BAND_METERS ||
                    ageNanos > FixPolicy.FIX_MAX_AGE_NANOS
            }
        if (!needsAnchorUpdate) return false
        val clamped =
            Location(rawLocation).apply {
                latitude = anchor.latitude
                longitude = anchor.longitude
                accuracy = anchor.accuracyMeters.toFloat()
                speed = 0f
                if (hasSpeedAccuracy()) speedAccuracyMetersPerSecond = 0f
            }
        return recordFix(clamped)
    }

    /** Evaluates [location] against [FixPolicy] and updates [lastKnownLocation] when accepted. */
    fun recordFix(location: Location): Boolean {
        val candidate = location.toFixCandidate() ?: return false
        val held = lastKnownLocation?.toFixCandidate()
        if (!FixPolicy.shouldAcceptFix(candidate, held)) return false
        lastKnownLocation = location
        return true
    }

    /** Applies a [MovementDetector] verdict to sensors and provider registrations. Main thread. */
    fun applyMotionTransition(transition: MotionTransition) {
        when (transition) {
            MotionTransition.BECAME_MOVING -> {
                Log.status(TAG_MOTION, "moving: switching to active location updates")
                registerAccelerometer()
                reconcileProviders()
            }
            MotionTransition.BECAME_STILL -> {
                Log.status(TAG_MOTION, "still: switching to low-power departure watch")
                reconcileProviders()
                significantMotionSensor?.let { sensor ->
                    if (accelerometerRegistered) {
                        sensorManager?.unregisterListener(sensorListener, accelerometer)
                        accelerometerRegistered = false
                    }
                    sensorManager?.requestTriggerSensor(triggerEventListener, sensor)
                }
            }
            MotionTransition.NONE -> Unit
        }
    }

    /**
     * Periodic tick (called every heartbeat): re-checks stillness, reconciles
     * provider registrations (including GPS no-lock assist and power-save
     * changes), and launches a forced fix when due. Main thread.
     */
    fun tick(): Job? {
        val nowMs = SystemClock.elapsedRealtime()
        applyMotionTransition(motion.onTick(nowMs))
        reconcileProviders(nowMs)
        return maybeRequestForcedFix(nowMs)
    }

    /** Reconciles active Android location listeners against [LocationProviderPolicy.plan]. Main thread. */
    fun reconcileProviders(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!::locationManager.isInitialized || !::powerManager.isInitialized) return
        val hasNetwork = isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        val hasGps = isProviderEnabled(LocationManager.GPS_PROVIDER)
        val powerSave = powerManager.isPowerSaveMode
        val gpsAssist =
            LocationProviderPolicy.shouldAssistWithGps(
                GpsAssistState(
                    isMoving = isMoving,
                    hasNetwork = hasNetwork,
                    lastNetworkFixElapsedMs = lastNetworkFixElapsedMs,
                    networkRequestElapsedMs = networkRequestElapsedMs,
                    lastNetworkFixAccuracyMeters = lastNetworkFixAccuracyMeters,
                    nowElapsedMs = nowMs,
                ),
            )
        val plan =
            LocationProviderPolicy.plan(
                ProviderPlanInput(
                    isMoving = isMoving,
                    powerSave = powerSave,
                    hasNetwork = hasNetwork,
                    hasGps = hasGps,
                    gpsAssistRequested = gpsAssist,
                ),
            )
        LocationProviderStatus.setUsingGpsFallback(plan.usingGpsFallback)
        reconcileNetwork(plan.network, nowMs)
        reconcileGps(plan.gps)
        reconcilePassive(plan.passive)
    }

    /** Updates whether the 15-minute active-check ceiling is armed. Main thread. */
    fun updateFixCeiling(sharing: Boolean) {
        if (fixCeilingEnabled == sharing) return
        fixCeilingEnabled = sharing
        Log.status(
            TAG_FIX_CEILING,
            if (sharing) "sharing: 15-min check ceiling on" else "not sharing: ceiling off",
        )
    }

    /** Evaluates and stamps whether a forced fix is due at [nowMs]. */
    fun forcedFixDue(nowMs: Long): ForcedFixReason? {
        if (forcedFixJob?.isActive == true) return null
        val interval = ForcedFixPolicy.intervalMs(isCharging(), powerManager.isPowerSaveMode)
        val heldMs = lastKnownLocation?.let { it.elapsedRealtimeNanos / NANOS_PER_MILLI }
        val reason =
            ForcedFixPolicy.dueReason(
                nowMs = nowMs,
                heldFixElapsedMs = heldMs,
                lastAttemptMs = lastForcedFixAttemptMs,
                intervalMs = interval,
                ceilingEnabled = fixCeilingEnabled,
            ) ?: return null
        lastForcedFixAttemptMs = nowMs
        return reason
    }

    /** Executes one forced current-location probe under a bounded partial wake lock. */
    suspend fun runForcedFix(reason: ForcedFixReason = ForcedFixReason.STALE_HELD_FIX) {
        val wakeLock = acquireWakeLock()
        try {
            if (probeCurrentFix(reason)) onForcedFixDisplayable()
        } finally {
            if (wakeLock?.isHeld == true) runCatching { wakeLock.release() }
        }
    }

    /** Reads current device battery percentage (0..100), or -1f when unavailable. */
    fun batteryPercent(): Float {
        if (!::batteryManager.isInitialized) return -1f
        return runCatching {
            batteryManager
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                .takeIf { it in 0..MAX_BATTERY_PERCENT }
                ?.toFloat()
        }.getOrNull() ?: -1f
    }

    private fun maybeRequestForcedFix(nowMs: Long): Job? {
        val reason = forcedFixDue(nowMs) ?: return forcedFixJob?.takeIf { it.isActive }
        val job = scope.launch { runForcedFix(reason) }
        forcedFixJob = job
        return job
    }

    private suspend fun probeCurrentFix(reason: ForcedFixReason): Boolean {
        val source =
            currentLocationSourceOverride
                ?: PlatformCurrentLocationSource(locationManager, context.mainExecutor)
        val hasNetwork = isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        val hasGps = isProviderEnabled(LocationManager.GPS_PROVIDER)
        val powerSave = powerManager.isPowerSaveMode
        val isCeiling = reason == ForcedFixReason.ACTIVE_CHECK_CEILING

        val network =
            if (hasNetwork) {
                source.current(LocationManager.NETWORK_PROVIDER, ForcedFixPolicy.NETWORK_TIMEOUT_MS)
            } else {
                null
            }
        val networkAcc = network?.let { deliverForcedFix(it) }
        var displayable = networkAcc != null && NoShowPolicy.isAccurateEnough(networkAcc)

        if (ForcedFixPolicy.shouldFallBackToGps(hasGps, hasNetwork, networkAcc, powerSave, isCeiling)) {
            val gps = source.current(LocationManager.GPS_PROVIDER, ForcedFixPolicy.GPS_TIMEOUT_MS)
            val gpsAcc = gps?.let { deliverForcedFix(it) }
            displayable = displayable || (gpsAcc != null && NoShowPolicy.isAccurateEnough(gpsAcc))
            Log.status(TAG_ENGINE, "forced fix ($reason): network acc=$networkAcc, gps acc=$gpsAcc")
        } else {
            Log.status(TAG_ENGINE, "forced fix ($reason): network acc=$networkAcc")
        }
        return displayable
    }

    private suspend fun deliverForcedFix(location: Location): Double? =
        withContext(Dispatchers.Main.immediate) { ingestLocationFix(location) }

    private fun reconcileNetwork(
        desired: ProviderRequest?,
        nowMs: Long,
    ) {
        if (desired == currentNetworkRequest) return
        runCatching { locationManager.removeUpdates(networkListener) }
        if (desired == null) {
            currentNetworkRequest = null
            lastNetworkFixElapsedMs = 0L
            lastNetworkFixAccuracyMeters = null
            networkRequestElapsedMs = 0L
            return
        }
        val registered =
            requestUpdates(
                provider = LocationManager.NETWORK_PROVIDER,
                request = desired,
                listener = networkListener,
            )
        currentNetworkRequest = if (registered) desired else null
        if (registered && desired.minDistanceMeters == 0f) {
            lastNetworkFixElapsedMs = 0L
            lastNetworkFixAccuracyMeters = null
            networkRequestElapsedMs = nowMs
        }
    }

    private fun reconcileGps(desired: ProviderRequest?) {
        if (desired == currentGpsRequest) return
        runCatching { locationManager.removeUpdates(gpsListener) }
        if (desired == null) {
            currentGpsRequest = null
            return
        }
        val registered =
            requestUpdates(
                provider = LocationManager.GPS_PROVIDER,
                request = desired,
                listener = gpsListener,
            )
        currentGpsRequest = if (registered) desired else null
    }

    private fun reconcilePassive(desired: ProviderRequest?) {
        if (desired == null) {
            if (passiveRequested) {
                runCatching { locationManager.removeUpdates(passiveListener) }
                passiveRequested = false
            }
            return
        }
        if (passiveRequested) return
        passiveRequested =
            requestUpdates(
                provider = LocationManager.PASSIVE_PROVIDER,
                request = desired,
                listener = passiveListener,
            )
    }

    private fun requestUpdates(
        provider: String,
        request: ProviderRequest,
        listener: LocationListener,
    ): Boolean =
        try {
            locationManager.requestLocationUpdates(
                provider,
                request.intervalMs,
                request.minDistanceMeters,
                context.mainExecutor,
                listener,
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }

    private fun isProviderEnabled(provider: String): Boolean =
        try {
            locationManager.isProviderEnabled(provider)
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: SecurityException) {
            false
        }

    private fun isCharging(): Boolean =
        if (!::batteryManager.isInitialized) {
            false
        } else {
            runCatching { batteryManager.isCharging }.getOrDefault(false)
        }

    private fun registerAccelerometer() {
        val sm = sensorManager ?: return
        val sensor = accelerometer ?: return
        if (accelerometerRegistered) return
        accelerometerRegistered = sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    private fun acquireWakeLock(): PowerManager.WakeLock? {
        val wl =
            forcedFixWakeLock ?: context
                .getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "findfamily:forced-fix")
                ?.apply { setReferenceCounted(false) }
                ?.also { forcedFixWakeLock = it }
        return try {
            wl?.acquire(FORCED_FIX_WAKE_LOCK_TIMEOUT_MS)
            wl
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            null
        }
    }
}

/** Feeds one fix from any provider into [LocationTrackingService.engine]. */
internal fun LocationTrackingService.onLocationFix(location: Location) {
    engine.onLocationFix(location)
}

/** Evaluates [location] against [FixPolicy] and updates [LocationTrackingService.lastKnownLocation]. */
internal fun LocationTrackingService.recordFix(location: Location) {
    engine.recordFix(location)
}

/** Runs one periodic keep-alive tick (stillness check, provider reconcile, forced-fix check). */
internal fun LocationTrackingService.keepAliveTick(): Job? = engine.tick()

/** Reconciles low-power and passive provider registrations with current power-save state. */
internal fun LocationTrackingService.refreshLowPowerUpdates() {
    engine.reconcileProviders()
}

/** Evaluates and records whether a forced fix is due at [nowMs]. */
internal fun LocationTrackingService.forcedFixDue(nowMs: Long): ForcedFixReason? = engine.forcedFixDue(nowMs)

/** Runs one forced current-location probe. */
internal suspend fun LocationTrackingService.runForcedFix(reason: ForcedFixReason = ForcedFixReason.STALE_HELD_FIX) {
    engine.runForcedFix(reason)
}

/** Updates whether the 15-minute active-check ceiling applies. */
internal fun LocationTrackingService.updateFixCeiling(sharing: Boolean) {
    engine.updateFixCeiling(sharing)
}

/** Re-evaluates sharing state and updates [LocationTrackingService.fixCeilingEnabled]. */
@Suppress("TooGenericExceptionCaught")
internal suspend fun LocationTrackingService.refreshFixCeiling() {
    val sharing =
        try {
            publisher.isSharingOut(directBootActive = directBootJob?.isActive == true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG_FIX_CEILING, "sharing check failed; ceiling left as is", e)
            return
        }
    withContext(Dispatchers.Main.immediate) { engine.updateFixCeiling(sharing) }
}
