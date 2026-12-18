package com.vayunmathur.clock.sync

import android.content.Context
import com.vayunmathur.clock.MainActivity
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.platform.AlarmScheduler
import com.vayunmathur.clock.platform.WorldClockCities
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.WearClockProtocol
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.wearlink.clock.WearClockWatchState
import com.vayunmathur.library.wearlink.clock.WearWorldClock
import com.vayunmathur.library.wearlink.clock.buildWearClockSnapshot
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.DataInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock

/** Phone-side wear status; absence of a watch is a normal state, never an error. */
data class WearClockSyncState(
    val companionPresent: Boolean = false,
    val lastPublishedAtMillis: Long? = null,
    val lastPublishedAlarmCount: Int = 0,
    /** generatedAtMillis the watch last reported applying; null when unreported. */
    val lastWatchAppliedAtMillis: Long? = null,
    /** Alarms the watch reports actually armed (display-only alarms excluded). */
    val watchArmedCount: Int = 0,
    val watchDisplayOnlyCount: Int = 0,
)

/**
 * Phone side of the wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports, the
 * alarm/world-clock snapshot is a data item, and the watch's request-sync
 * is a message handled here while this process lives. There is no
 * Play-services listener service: a request arriving while the phone app
 * is dead waits until it next runs, and the snapshot republishes on
 * reconnect and on every alarm/world-clock change.
 */
class WearClockSync private constructor(
    context: Context,
) {
    /** Process-wide [WearClockSync] singleton and publish debounce constants. */
    companion object {
        private const val TAG = "WearClockSync"
        private const val PUBLISH_DEBOUNCE_MS = 1_000L

        @Volatile
        private var instance: WearClockSync? = null

        /** The process-wide sync (activity and any future settings UI agree on one). */
        fun get(context: Context): WearClockSync {
            val appContext = context.applicationContext
            val existing = instance
            if (existing != null && existing.appContext === appContext) return existing
            return synchronized(this) {
                val again = instance
                if (again != null && again.appContext === appContext) {
                    again
                } else {
                    WearClockSync(appContext).also { instance = it }
                }
            }
        }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(WearClockSyncState())
    val state: StateFlow<WearClockSyncState> = _state.asStateFlow()

    private val listener =
        object : WearLinkListener {
            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearClockProtocol.WATCH_STATE_PATH) return
                val watchState =
                    runCatching {
                        WearClockProtocol.json.decodeFromString<WearClockWatchState>(body.decodeToString())
                    }.getOrNull() ?: return
                _state.update {
                    it.copy(
                        lastWatchAppliedAtMillis =
                            watchState.appliedGeneratedAtMillis.takeIf { applied -> applied > 0L },
                        watchArmedCount = watchState.armedCount,
                        watchDisplayOnlyCount = watchState.displayOnlyCount,
                    )
                }
            }

            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (path.endsWith("/open-on-phone")) {
                    OpenOnPhoneLauncher.launch(
                        appContext,
                        MainActivity::class.java,
                        body.decodeToString(),
                    )
                    return
                }
                if (path != WearClockProtocol.REQUEST_SYNC_PATH) return
                scope.launch { publishSnapshot() }
            }
        }

    // Conduit appId = first path segment of the clock paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node =
        WearLinkClientNode(
            appContext,
            ConduitProtocol.routeKey(WearClockProtocol.SNAPSHOT_PATH),
            listener,
        )

    private val started = AtomicBoolean(false)
    private var pendingPublish: Job? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            node.state.collect { linkState ->
                val present = linkState is WearLinkState.Connected
                val wasPresent = _state.value.companionPresent
                _state.update { it.copy(companionPresent = present) }
                if (present && !wasPresent) syncNow()
            }
        }
        // Republish (debounced) whenever the phone's alarms or world-clock
        // list changes, so the watch snapshot never silently goes stale.
        scope.launch {
            val repository = ClockRepository.get(appContext)
            val ds = ClockPrefs.get(appContext).dataStore
            combine(repository.alarms, WorldClockCities.flow(ds)) { alarms, _ -> alarms }
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.status(TAG, "clock change observer stopped: ${e.message}")
                }.collect { onClockChanged() }
        }
        node.start()
    }

    /** Clock data changed: republish shortly, coalescing bursts (bulk edits). */
    fun onClockChanged() {
        if (!_state.value.companionPresent) return
        pendingPublish?.cancel()
        pendingPublish =
            scope.launch {
                delay(PUBLISH_DEBOUNCE_MS)
                publishSnapshot()
            }
    }

    /** Manual sync; publishes even when presence is stale/unknown. */
    fun syncNow() {
        scope.launch { publishSnapshot() }
    }

    /**
     * Wait for the conduit service binding (up to [timeoutMs]) and publish a
     * fresh snapshot. Used by [ConduitSyncTriggerReceiver] inside `goAsync()`
     * so the broadcast does not finish before the snapshot reaches the conduit.
     */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = 7_000L): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) {
            Log.status(TAG, "conduit did not bind within ${timeoutMs}ms")
            return false
        }
        return publishSnapshot()
    }

    /** Build the bounded snapshot from Room + world-clock prefs and publish it. */
    suspend fun publishSnapshot(): Boolean {
        val snapshot = withContext(Dispatchers.IO) { buildSnapshot() } ?: return false
        val sent =
            node.putData(
                WearClockProtocol.SNAPSHOT_PATH,
                WearClockProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            )
        if (sent) {
            _state.update {
                it.copy(
                    lastPublishedAtMillis = snapshot.generatedAtMillis,
                    lastPublishedAlarmCount = snapshot.alarms.size,
                )
            }
        } else {
            Log.status(TAG, "publish snapshot not delivered (conduit link not connected)")
        }
        return sent
    }

    // Broad catch is deliberate: Room or asset parsing can throw undocumented RuntimeExceptions.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun buildSnapshot(): WearClockSnapshot? =
        try {
            val repository = ClockRepository.get(appContext)
            val alarms =
                repository.getAllAlarms().map { alarm ->
                    WearClockAlarm(
                        alarmId = alarm.id,
                        label = alarm.name,
                        hour = alarm.time.hour,
                        minute = alarm.time.minute,
                        daysMask = alarm.days,
                        enabled = alarm.enabled,
                        phoneNextTriggerMillis =
                            if (alarm.enabled) {
                                runCatching { AlarmScheduler.calculateNextTriggerMillis(alarm) }
                                    .getOrDefault(0L)
                            } else {
                                0L
                            },
                        vibrate = alarm.vibrate,
                        snoozeMinutes = alarm.snoozeMinutes,
                    )
                }
            val ds = ClockPrefs.get(appContext).dataStore
            val cities = WorldClockCities.get(ds)
            val zoneByCity = loadCityZones()
            val worldClocks =
                cities.mapNotNull { city ->
                    zoneByCity[city]?.let { WearWorldClock(city = city, timezoneId = it) }
                }
            buildWearClockSnapshot(
                alarms = alarms,
                worldClocks = worldClocks,
                generatedAtMillis = Clock.System.now().toEpochMilliseconds(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "build snapshot failed: ${e.message}")
            null
        }

    /**
     * City -> IANA zone from the bundled cities.bin (same packed format the
     * ViewModel parses; duplicated here because the sync must be able to
     * publish without a ViewModel alive).
     */
    private fun loadCityZones(): Map<String, String> =
        runCatching {
            appContext.assets.open("cities.bin").use { input ->
                val data = DataInputStream(input.buffered())
                val magic = ByteArray(4).also { data.readFully(it) }
                require(String(magic, Charsets.US_ASCII) == "CTB1") { "bad cities.bin magic" }
                val timezones =
                    Array(data.readInt()) {
                        val bytes = ByteArray(data.readUnsignedByte())
                        data.readFully(bytes)
                        String(bytes, Charsets.UTF_8)
                    }
                val map = LinkedHashMap<String, String>()
                repeat(data.readInt()) {
                    val name = ByteArray(data.readUnsignedShort())
                    data.readFully(name)
                    map[String(name, Charsets.UTF_8)] = timezones[data.readUnsignedShort()]
                }
                map
            }
        }.getOrDefault(emptyMap())
}
