package com.vayunmathur.findfamily.platform

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.UserManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import com.vayunmathur.findfamily.BuildConfig
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.DirectBootStore
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.OwnFixStamps
import com.vayunmathur.findfamily.data.PoweredOffKeyStore
import com.vayunmathur.findfamily.data.TrackerStore
import com.vayunmathur.findfamily.domain.MotionTransition
import com.vayunmathur.findfamily.domain.MovementDetector
import com.vayunmathur.findfamily.domain.PublishCadencePolicy
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.notifications.createNotification
import com.vayunmathur.findfamily.notifications.createNotificationWithCategory
import com.vayunmathur.findfamily.notifications.createUwbRequestNotification
import com.vayunmathur.findfamily.notifications.notifyEntryExit
import com.vayunmathur.findfamily.notifications.setupNotificationChannels
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.work.startRepeatedTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Foreground service that coordinates device location acquisition, E2EE relay
 * publishing/receiving, place enrichment, Direct Boot pre-unlock reporting,
 * UWB Find Nearby hosting, and BLE crowd-finding.
 *
 * All domain decisions live in pure `domain/` policies (`FixPolicy`,
 * `MovementDetector`, `WifiAnchorPolicy`, `LocationProviderPolicy`,
 * `ForcedFixPolicy`, `WaypointMembershipPolicy`, `PublishCadencePolicy`,
 * `IngestSequencing`, `PairAuth`), and each Android subsystem is encapsulated
 * in its own adapter:
 * - [LocationAcquisitionEngine] — sensors, provider reconciliation, forced fixes
 * - [LocationEnricher] — self + peer + waypoint-CRUD place enrichment
 * - [LocationPublishPipeline] — deduplicated outbound publishing & mirror sync
 * - [LocationInboundPipeline] — pair-ID auth, sequencing, UWB & PoF grant routing
 */
class LocationTrackingService :
    Service(),
    SensorEventListener {
    internal val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val lazyRepository by lazy { FindFamilyRepository.get(this) }

    /** Test seam: an externally built repository instead of the SQLCipher singleton. */
    internal var repositoryOverride: FindFamilyRepository? = null
    internal val repository: FindFamilyRepository get() = repositoryOverride ?: lazyRepository

    internal val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    internal val enricher: LocationEnricher by lazy { LocationEnricher.forContext(this) }

    internal val engine: LocationAcquisitionEngine by lazy {
        LocationAcquisitionEngine(
            context = this,
            scope = serviceScope,
            sensorListener = this,
            onAcceptedFix = { wakeChannel.trySend(Unit) },
            onForcedFixDisplayable = { publishCheckedFix() },
        )
    }

    internal val publisher: LocationPublishPipeline by lazy {
        LocationPublishPipeline(
            context = this,
            repositoryProvider = { repository },
            engine = engine,
            enricher = enricher,
        )
    }

    internal val inbound: LocationInboundPipeline by lazy {
        LocationInboundPipeline(
            context = this,
            scope = serviceScope,
            repositoryProvider = { repository },
            enricher = enricher,
            poweredOffKeysProvider = { poweredOffKeys },
            callbacks =
                EnrichmentCallbacks(
                    onLowBattery = { user ->
                        createNotificationWithCategory(
                            user.name,
                            getString(R.string.notification_low_battery, user.name),
                            "BATTERY_LOW",
                            user.id,
                        )
                    },
                    onEntryExit = { user, waypointName, arrival ->
                        val resId =
                            if (arrival) {
                                R.string.notification_entered_waypoint
                            } else {
                                R.string.notification_exited_waypoint
                            }
                        notifyEntryExit(user, getString(resId, user.name, waypointName), arrival)
                    },
                ),
            onUwbRequestNotification = { senderName, senderId ->
                createUwbRequestNotification(senderName, senderId)
            },
        )
    }

    // Delegated accessors for subsystems and tests.
    internal var locationManager: LocationManager
        get() = engine.locationManager
        set(value) {
            engine.locationManager = value
        }
    internal var powerManager: PowerManager
        get() = engine.powerManager
        set(value) {
            engine.powerManager = value
        }
    internal var bm: BatteryManager
        get() = engine.batteryManager
        set(value) {
            engine.batteryManager = value
        }
    internal var lastKnownLocation: Location?
        get() = engine.lastKnownLocation
        set(value) {
            engine.lastKnownLocation = value
        }
    internal val motion: MovementDetector get() = engine.motion
    internal val isMoving: Boolean get() = engine.isMoving
    internal val passiveListener: LocationListener get() = engine.passiveListener
    internal val lowPowerIntervalMs: Long get() = engine.lowPowerIntervalMs
    internal val passiveRequested: Boolean get() = engine.passiveRequested
    internal var lastForcedFixAttemptMs: Long?
        get() = engine.lastForcedFixAttemptMs
        set(value) {
            engine.lastForcedFixAttemptMs = value
        }
    internal val fixCeilingEnabled: Boolean get() = engine.fixCeilingEnabled
    internal var currentLocationSourceOverride: CurrentLocationSource?
        get() = engine.currentLocationSourceOverride
        set(value) {
            engine.currentLocationSourceOverride = value
        }
    internal var publishRoster: List<DirectBootStore.Target>
        get() = publisher.publishRoster
        set(value) {
            publisher.publishRoster = value
        }
    internal var lastSeededMirror: String?
        get() = publisher.lastSeededMirror
        set(value) {
            publisher.lastSeededMirror = value
        }

    private val trackingMutex = Mutex()

    @Volatile
    internal var trackingInitialized = false
    private var heartbeatJob: Job? = null
    private var waypointObserverJob: Job? = null
    internal var directBootJob: Job? = null

    internal val unlockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (intent.action == Intent.ACTION_USER_UNLOCKED) onUserUnlocked()
            }
        }
    internal var unlockReceiverRegistered = false

    // Crowd-finding stores and jobs (owned by LocationTrackingCrowdFinding.kt).
    internal var trackerStore: TrackerStore? = null
    internal var trackerScanJob: Job? = null
    internal var poweredOffKeys: PoweredOffKeyStore? = null
    internal var poweredOffScanJob: Job? = null
    internal var lastPoweredOffPollMs: Long = 0L

    override fun onSensorChanged(event: SensorEvent?) {
        engine.onSensorChanged(event)
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) {
        // Sensor accuracy changes do not affect linear-acceleration motion gating.
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Networking.bindSpoolContext(this)
        setupNotificationChannels()
        FinalLocationReporter.start(this, { lastKnownLocation }, { publishRoster })
        if (!FormFactor.isWatch(this)) {
            WearFindFamilySync.get(this).start()
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (!LocationServiceController.hasFineLocationPermission(this)) {
            startForegroundSafely(createNotification())
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startForegroundSafely(createNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (isUserUnlocked()) startTracking() else startDirectBootTracking()
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        FinalLocationReporter.stop(this)
        if (unlockReceiverRegistered) {
            runCatching { unregisterReceiver(unlockReceiver) }
            unlockReceiverRegistered = false
        }
        serviceScope.cancel()
        Networking.stopLive()
        engine.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    internal fun isUserUnlocked(): Boolean = getSystemService(UserManager::class.java)?.isUserUnlocked ?: true

    internal fun registerSensors() {
        engine.start()
    }

    internal fun startMovingNow() {
        engine.startMovingNow()
    }

    internal fun applyMotionTransition(transition: MotionTransition) {
        engine.applyMotionTransition(transition)
    }

    internal fun setupLocationUpdates() {
        engine.reconcileProviders()
    }

    internal fun startTracking() {
        serviceScope.launch {
            trackingMutex.withLock {
                if (!trackingInitialized) {
                    initializeUnlockedSubsystems()
                    trackingInitialized = true
                }
                launchHeartbeatLoop()
                launchWaypointObserver()
                replayPreUnlockInbound()
                Networking.startLive(
                    serviceScope,
                    onLocations = { inbound.processIncomingFixes(it) },
                    onUwb = { inbound.handleUwbEnvelopes(it) },
                )
                if (BuildConfig.DEV_BUILD) startTrackerScanner()
                startPoweredOffScanner()
            }
        }
    }

    internal suspend fun publishCheckedFix() {
        if (directBootJob?.isActive == true) {
            publisher.publishDirectBoot(publishRoster, force = true)
        } else {
            publisher.syncUnlocked(force = true)
        }
    }

    private suspend fun initializeUnlockedSubsystems() {
        val dataStore = DataStoreUtils.getInstance(this)
        Networking.init(repository, dataStore, getString(R.string.me_label))
        OwnFixStamps.seedFromStore(this)
        UwbSessionManager.init(this, repository)
        if (BuildConfig.DEV_BUILD) {
            trackerStore = TrackerStore(dataStore)
        }
        poweredOffKeys = PoweredOffKeyStore(DirectBootStore.store(this))
        withContext(Dispatchers.Main) {
            engine.start()
            if (lastKnownLocation == null) engine.startMovingNow() else engine.reconcileProviders()
        }
    }

    // Broad catch is deliberate: one transient failure must not terminate the service heartbeat loop.
    @Suppress("TooGenericExceptionCaught")
    private fun launchHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob =
            serviceScope.launch {
                while (isActive) {
                    if (!LocationServiceController.hasFineLocationPermission(this@LocationTrackingService)) {
                        withContext(Dispatchers.Main) { stopSelf() }
                        break
                    }
                    refreshFixCeiling()
                    withContext(Dispatchers.Main) { engine.tick() }
                    publisher.syncUnlocked(force = false)
                    runLoopStep(TAG_DIRECT_BOOT, "mirror seed failed") { publisher.seedDirectBootMirror() }
                    if (BuildConfig.DEV_BUILD) {
                        runLoopStep("FF-Tracker", "tracker poll failed") { pollTrackerReports() }
                    }
                    runLoopStep(TAG_POWERED_OFF, "powered-off poll failed") { pollPoweredOffSightings() }
                    withTimeoutOrNull(PublishCadencePolicy.HEARTBEAT_INTERVAL_MS) {
                        wakeChannel.receive()
                    }
                }
            }
    }

    // Broad catch is deliberate: Room observer errors must not bring down the service scope.
    @Suppress("TooGenericExceptionCaught")
    private fun launchWaypointObserver() {
        if (waypointObserverJob?.isActive == true) return
        waypointObserverJob =
            serviceScope.launch {
                try {
                    repository.waypoints
                        .map { list -> list.map { "${it.id}:${it.name}:${it.range}:${it.coord.lat}:${it.coord.lon}" } }
                        .distinctUntilChanged()
                        .collect {
                            LocationEnricher.reconcileAllUsers(this@LocationTrackingService, repository)
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG_SERVICE, "waypoint observer stopped", e)
                }
            }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun runLoopStep(
        tag: String,
        message: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(tag, message, e)
        }
    }

    private fun startForegroundSafely(
        notification: Notification,
        type: Int? = null,
    ): Boolean =
        try {
            if (type != null) {
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: SecurityException) {
            Log.status(TAG_SERVICE, "startForeground denied", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG_SERVICE, "startForeground not allowed", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_SERVICE, "startForeground invalid type", e)
            false
        }

    /** Notification channels, log tags, and service constants for [LocationTrackingService]. */
    companion object {
        private const val TAG_SERVICE = "LocationTrackingService"
        private const val NOTIFICATION_ID = 101

        internal const val CHANNEL_ID = "location_tracking_channel"
        internal const val BATTERY_CHANNEL_ID = "battery_channel"
        internal const val ENTRY_EXIT_CHANNEL_ID = "entry_exit_channel"
        internal const val UWB_REQUEST_CHANNEL_ID = "uwb_request_channel"

        internal const val TAG_DIRECT_BOOT = "FF-DirectBoot"
        internal const val TAG_POWERED_OFF = "FF-PoweredOff"

        /** How often to drain powered-off sightings. */
        internal const val POWERED_OFF_POLL_INTERVAL_MS: Long = 5 * 60 * 1000L
    }
}

/**
 * Reverse-geocodes a coordinate, or returns null if unavailable or timed out.
 *
 * Checks [Geocoder.isPresent] first for devices without Play Services/microG,
 * handles `onError` on API 33+, and bounds the network call with a 15 s timeout.
 */
suspend fun Context.fetchAddress(
    lat: Double,
    lng: Double,
): Address? {
    if (!Geocoder.isPresent()) return null
    return withTimeoutOrNull(15.seconds) {
        suspendCancellableCoroutine { continuation ->
            val geocoder = Geocoder(this@fetchAddress, Locale.getDefault())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                geocoder.getFromLocation(
                    lat,
                    lng,
                    1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (continuation.isActive) continuation.resume(addresses.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    },
                )
            } else {
                try {
                    @Suppress("DEPRECATION")
                    val address = geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
                    if (continuation.isActive) continuation.resume(address)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }
}

/** Periodic worker that reconciles the tracking service with current permission and tracking state. */
class ServiceRestartWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result =
        try {
            LocationServiceController.syncServiceState(applicationContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
}

/** Schedules the 15-minute WorkManager reconcile that keeps [LocationTrackingService] running when enabled. */
fun ensureSync(context: Context) {
    startRepeatedTask<ServiceRestartWorker>(
        context,
        "Location Sync",
        15.minutes,
        ExistingWorkPolicy.REPLACE,
        ExistingPeriodicWorkPolicy.REPLACE,
    )
}
