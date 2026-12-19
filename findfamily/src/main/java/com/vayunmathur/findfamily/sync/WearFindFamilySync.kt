package com.vayunmathur.findfamily.sync

import android.content.Context
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.WatchDeviceLocationStore
import com.vayunmathur.findfamily.domain.RingPolicy
import com.vayunmathur.findfamily.platform.RingController
import com.vayunmathur.library.wearlink.findfamily.WearDeviceKind
import com.vayunmathur.library.wearlink.findfamily.WearRingRequest
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.library.wearlink.findfamily.WearAlert
import com.vayunmathur.library.wearlink.findfamily.WearAlertKind
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyOp
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearOpKind
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.WearWatchState
import com.vayunmathur.library.wearlink.findfamily.buildWearSnapshot
import com.vayunmathur.library.wearlink.findfamily.wearMotionFor
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.LocationServiceController
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlin.math.roundToInt

/** Phone-side wear status; absence of a watch is a normal state, never an error. */
data class WearFindFamilySyncState(
    val companionPresent: Boolean = false,
    val lastPublishedAtMillis: Long? = null,
    val lastPublishedPeopleCount: Int = 0,
    val lastWatchAppliedAtMillis: Long? = null,
    val watchLocationUpdatedAtMillis: Long? = null,
)

/**
 * Phone side of the FindFamily wear companion over the Watch conduit
 * client (:library:wearlink `WearLinkClientNode`: a Messenger binding
 * to the Watch app's conduit service, not an RFCOMM link this app
 * owns): presence is the peer-link Connected state the conduit
 * reports, the all-people snapshot is a data item, and the watch's
 * request-sync / ops are messages handled here while this process
 * lives. There is no Play-services listener service: a request
 * arriving while the phone app is dead waits until it next runs, and
 * the snapshot republishes on reconnect.
 *
 * The phone is the source of truth and the only E2EE endpoint: peer
 * reports are decrypted into Room by the existing pipeline, and this
 * class reads that already-decrypted state to build all-people location
 * summaries (see [WearFindFamilyProtocol] for the privacy boundary).
 * Watch ops apply here: STOP_SHARING_NOW flips the same global sharing
 * switch as the Quick Settings tile ([LocationServiceController]),
 * REQUEST_REFRESH republishes from the freshest Room state and nudges
 * the tracking service to reconcile — it does not fake a fresh peer fix,
 * peers still publish on their own heartbeat.
 */
class WearFindFamilySync private constructor(context: Context) {

    companion object {
        private const val TAG = "WearFindFamilySync"

        @Volatile
        private var instance: WearFindFamilySync? = null

        /** The process-wide sync (activity must agree on one). */
        fun get(context: Context): WearFindFamilySync = instance ?: synchronized(this) {
            instance ?: WearFindFamilySync(context.applicationContext).also { instance = it }
        }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal var repositoryOverride: FindFamilyRepository? = null
    private val repository get() = repositoryOverride ?: FindFamilyRepository.get(appContext)

    private val _state = MutableStateFlow(WearFindFamilySyncState())
    val state: StateFlow<WearFindFamilySyncState> = _state.asStateFlow()

    private val listener = object : WearLinkListener {
        override fun onData(path: String, body: ByteArray) {
            if (path == WearFindFamilyProtocol.WATCH_LOCATION_PATH) {
                val watchLocation = runCatching {
                    WearFindFamilyProtocol.json.decodeFromString<WearWatchLocation>(body.decodeToString())
                }.getOrNull() ?: return
                val store = WatchDeviceLocationStore.get(appContext)
                if (store.set(watchLocation)) {
                    val applied = store.latest.value?.updatedAtMillis?.takeIf { v -> v > 0L }
                    _state.update { it.copy(watchLocationUpdatedAtMillis = applied) }
                }
                return
            }
            if (path != WearFindFamilyProtocol.WATCH_STATE_PATH) return
            val watchState = runCatching {
                WearFindFamilyProtocol.json.decodeFromString<WearWatchState>(body.decodeToString())
            }.getOrNull() ?: return
            _state.update {
                it.copy(lastWatchAppliedAtMillis = watchState.appliedGeneratedAtMillis.takeIf { v -> v > 0L })
            }
        }

        override fun onMessage(path: String, body: ByteArray) {
            if (path.endsWith("/open-on-phone")) {
                OpenOnPhoneLauncher.launch(appContext, com.vayunmathur.findfamily.MainActivity::class.java, body.decodeToString())
                return
            }
            when (path) {
                WearFindFamilyProtocol.RING_PATH -> {
                    val request = runCatching {
                        WearFindFamilyProtocol.json.decodeFromString<WearRingRequest>(body.decodeToString())
                    }.getOrNull() ?: return
                    if (request.target != WearDeviceKind.PHONE) return
                    if (!RingPolicy.isFresh(request.requestedAtMillis, System.currentTimeMillis())) return
                    RingController.start(appContext, ringId = request.ringId)
                }
                WearFindFamilyProtocol.DEVICE_UWB_PATH -> {
                    val message = runCatching {
                        WearFindFamilyProtocol.json.decodeFromString<WearDeviceUwbMessage>(body.decodeToString())
                    }.getOrNull() ?: return
                    val sender: suspend (WearDeviceUwbMessage) -> Boolean = { out: WearDeviceUwbMessage ->
                        node.sendMessage(WearFindFamilyProtocol.DEVICE_UWB_PATH, WearFindFamilyProtocol.json.encodeToString(out).encodeToByteArray(), requireAck = true)
                    }
                    DeviceUwbCoordinator.handleMessage(appContext, message, sender)
                }
                WearFindFamilyProtocol.REQUEST_SYNC_PATH -> scope.launch { publishSnapshot() }
                WearFindFamilyProtocol.OP_PATH -> {
                    val op = runCatching {
                        WearFindFamilyProtocol.json.decodeFromString<WearFindFamilyOp>(body.decodeToString())
                    }.getOrNull()
                    if (op == null) {
                        Log.status(TAG, "ignoring malformed wear op")
                        return
                    }
                    scope.launch { applyWearOp(op) }
                }
            }
        }
    }

    // Conduit appId = first path segment of the findfamily paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node: WearLinkClientNode = WearLinkClientNode(
        appContext,
        ConduitProtocol.routeKey(WearFindFamilyProtocol.SNAPSHOT_PATH),
        listener,
    )
    @Volatile
    private var started = false
    internal val isStarted: Boolean get() = started
    private val syncLock = Any()
    private var pendingPublish: Job? = null

    fun start() {
        synchronized(syncLock) {
            if (started) return
            started = true
        }
        scope.launch {
            node.state.collect { linkState ->
                val present = linkState is WearLinkState.Connected
                val wasPresent = _state.value.companionPresent
                _state.update { it.copy(companionPresent = present) }
                if (present && !wasPresent) {
                    runCatching { publishSnapshot() }
                        .onFailure { Log.status(TAG, "publish on connect failed", it) }
                    runCatching { requestWatchLocation() }
                        .onFailure { Log.status(TAG, "request watch location on connect failed", it) }
                    startLiveCollectorsOnce()
                }
            }
        }
        // No eager Room collectors here: the SQLCipher store is opened by
        // the existing ViewModel/service flows, and this sync publishes on
        // connect, on watch request/op, and via [WearFindFamilySync] callers.
        // (Debounced live republishing can ride those flows later without
        // making MainActivity launch open the database on its own.)
        node.start()
    }

    /** Ring the paired watch (own companion device only); false when no conduit session is live. */
    suspend fun ringWatch(): Boolean = node.sendMessage(
        WearFindFamilyProtocol.RING_PATH,
        WearFindFamilyProtocol.json.encodeToString(
            WearRingRequest(
                target = WearDeviceKind.WATCH,
                requestedAtMillis = System.currentTimeMillis(),
                ringId = "watch-" + System.currentTimeMillis(),
            ),
        ).encodeToByteArray(),
        requireAck = true,
    )

    /** Ask the paired watch for a fresh background location fix (wakes the watch process if dead/frozen). */
    suspend fun requestWatchLocation(): Boolean =
        node.sendMessage(WearFindFamilyProtocol.REQUEST_WATCH_LOCATION_PATH, ByteArray(0), requireAck = false)

    /** Non-blocking watch-location refresh (waits for conduit bind first). */
    fun requestWatchLocationAsync() {
        scope.launch {
            start()
            if (!node.awaitBound(5_000L)) return@launch
            runCatching { requestWatchLocation() }
        }
    }

    /** Start UWB finding of the paired watch (device-only); false when UWB/conduit unavailable. */
    suspend fun startFindingWatch(): Boolean {
        val sender: suspend (WearDeviceUwbMessage) -> Boolean = { out: WearDeviceUwbMessage ->
            node.sendMessage(WearFindFamilyProtocol.DEVICE_UWB_PATH, WearFindFamilyProtocol.json.encodeToString(out).encodeToByteArray(), requireAck = true)
        }
        return DeviceUwbCoordinator.startFinding(appContext, sender)
    }

    /** Stop UWB finding of the paired watch and notify the watch via FIND_STOP. */
    fun stopFindingWatch() {
        val sender: suspend (WearDeviceUwbMessage) -> Boolean = { out: WearDeviceUwbMessage ->
            node.sendMessage(WearFindFamilyProtocol.DEVICE_UWB_PATH, WearFindFamilyProtocol.json.encodeToString(out).encodeToByteArray(), requireAck = true)
        }
        scope.launch { DeviceUwbCoordinator.stopFinding(sender) }
    }

    /**
     * Wait for the conduit service binding up to [timeoutMs], then build and
     * publish the snapshot before returning. Used by [ConduitSyncTriggerReceiver]
     * inside `goAsync()` so a cold-started process finishes publishing before
     * `pending.finish()`.
     */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = 7_000L): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) {
            Log.status(TAG, "conduit not bound within ${timeoutMs}ms; skipping push")
            return false
        }
        return publishSnapshot()
    }

    internal suspend fun handleWakeUwbMessage(
        message: WearDeviceUwbMessage,
        timeoutMs: Long = 5_000L,
    ) {
        if (!node.awaitBound(timeoutMs)) return
        val sender: suspend (WearDeviceUwbMessage) -> Boolean = { out ->
            node.sendMessage(
                WearFindFamilyProtocol.DEVICE_UWB_PATH,
                WearFindFamilyProtocol.json.encodeToString(out).encodeToByteArray(),
                requireAck = true,
            )
        }
        DeviceUwbCoordinator.handleMessage(appContext, message, sender)
    }

    fun triggerPush() {
        scope.launch { runCatching { awaitBoundAndPublish() } }
    }

    private var liveCollectorsStarted = false

    /** Debounced live republishing, started only after a watch actually connects. */
    internal fun startLiveCollectorsOnce() {
        synchronized(syncLock) {
            if (liveCollectorsStarted) return
            liveCollectorsStarted = true
        }
        fun republishSoon() {
            synchronized(syncLock) {
                pendingPublish?.cancel()
                pendingPublish = scope.launch {
                    delay(1_000)
                    runCatching { publishSnapshot() }
                }
            }
        }
        scope.launch { runCatching { repository.users.collect { republishSoon() } } }
        scope.launch { runCatching { repository.latestLocationByUser.collect { republishSoon() } } }
        scope.launch { runCatching { repository.noShowAlerts.collect { republishSoon() } } }
        scope.launch { runCatching { LocationServiceController.globalSharingEnabledFlow(appContext).collect { republishSoon() } } }
    }

    /** Applies one watch op on the phone (source of truth). Visible for tests. */
    internal suspend fun applyWearOp(op: WearFindFamilyOp) {
        when (op.kind) {
            WearOpKind.STOP_SHARING_NOW ->
                LocationServiceController.setGlobalSharingEnabled(appContext, false)
            WearOpKind.REQUEST_REFRESH -> LocationServiceController.syncServiceState(appContext)
        }
        publishSnapshot()
    }

    /** Build the all-people snapshot from Room and publish it as a data item. */
    suspend fun publishSnapshot(): Boolean {
        val snapshot = buildPhoneSnapshot()
        val sent = node.putData(
            WearFindFamilyProtocol.SNAPSHOT_PATH,
            WearFindFamilyProtocol.json.encodeToString(snapshot).encodeToByteArray(),
        )
        if (sent) {
            _state.update {
                it.copy(
                    lastPublishedAtMillis = snapshot.generatedAtMillis,
                    lastPublishedPeopleCount = snapshot.people.size,
                )
            }
        } else {
            Log.status(TAG, "publish snapshot not delivered (conduit link not connected)")
        }
        return sent
    }

    /** Room -> wire snapshot. Pure mapping except for the repository reads. */
    internal suspend fun buildPhoneSnapshot() = run {
        val selfId = Networking.userid.takeIf { it != 0L }
            ?: runCatching { DataStoreUtils.getInstance(appContext).getLongAwait("userid") }.getOrDefault(0L)
        val users = repository.getAllUsers().filter {
            it.requestStatus == RequestStatus.MUTUAL_CONNECTION ||
                it.requestStatus == RequestStatus.AWAITING_RESPONSE ||
                (selfId != 0L && it.id == selfId)
        }
        val latest = repository.latestLocationsOnce().associateBy { it.userid }
        val waypoints = runCatching { repository.waypointStore.getAll() }.getOrDefault(emptyList())
        val waypointNames = waypoints.associate { it.id to it.name }
        val people = users.map { user ->
            val loc = latest[user.id]
            val sighting = loc?.source == LocationSource.NETWORK_SIGHTING
            WearPerson(
                id = user.id,
                name = user.name,
                placeLabel = user.locationName.takeUnless { it == "Unnamed Location" }.orEmpty(),
                placeSinceMillis = user.lastLocationChangeTime.toEpochMilliseconds(),
                latE7 = loc?.coord?.lat?.takeIf { it.isFinite() }?.let { (it * 1e7).roundToInt() },
                lonE7 = loc?.coord?.lon?.takeIf { it.isFinite() }?.let { (it * 1e7).roundToInt() },
                accuracyMeters = if (sighting || loc == null || !loc.acc.isFinite() || loc.acc < 0f) -1 else loc.acc.roundToInt(),
                updatedAtMillis = loc?.timestamp?.toEpochMilliseconds() ?: 0L,
                reportedAtMillis = loc?.reportedAt?.toEpochMilliseconds() ?: 0L,
                batteryPercent = if (sighting || loc == null || !loc.battery.isFinite() || loc.battery < 0f) -1 else loc.battery.roundToInt().coerceIn(0, 100),
                motion = wearMotionFor(loc?.speed, loc != null && !sighting),
                source = loc?.source?.name.orEmpty(),
                sharingEnabled = user.sendingEnabled,
                isSelf = selfId != 0L && user.id == selfId,
            )
        }
        val alerts = buildList {
            for (person in people) {
                if (person.placeLabel.isNotBlank()) {
                    add(WearAlert(WearAlertKind.AT_PLACE, person.id, person.placeLabel, person.placeSinceMillis))
                }
            }
            val noShows = runCatching { repository.noShowAlertStore.getAll() }.getOrDefault(emptyList())
            for (alert in noShows) {
                add(
                    WearAlert(
                        kind = WearAlertKind.NOSHOW,
                        personId = alert.watchedUserId,
                        placeLabel = alert.waypointId?.let { waypointNames[it] }.orEmpty(),
                        atMillis = alert.expectedAt.toEpochMilliseconds(),
                        fired = alert.fired,
                    ),
                )
            }
        }
        buildWearSnapshot(
            candidates = people,
            alerts = alerts,
            sharingEnabled = LocationServiceController.isGlobalSharingEnabled(appContext),
            generatedAtMillis = System.currentTimeMillis(),
        )
    }
}
