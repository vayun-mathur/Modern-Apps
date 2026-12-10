package com.vayunmathur.calendar.sync

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.domain.toIcalBasic
import com.vayunmathur.calendar.domain.toIcalUtcDateTime
import com.vayunmathur.calendar.platform.FormFactor
import com.vayunmathur.calendar.platform.ReminderScheduler
import com.vayunmathur.calendar.widget.CalendarGlanceWidget
import com.vayunmathur.calendar.widget.CalendarMonthGlanceWidget
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarOp
import com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import com.vayunmathur.library.wearlink.calendar.WearWatchState
import com.vayunmathur.library.wearlink.calendar.buildWearSnapshot
import com.vayunmathur.library.wearlink.calendar.wearCompanionPresent
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Phone-side wear status the Settings screen shows; absence is a normal state, never an error. */
data class WearSyncState(
    val companionPresent: Boolean = false,
    /** When the phone last published a snapshot, epoch millis; null when never. */
    val lastPublishedAtMillis: Long? = null,
    /** generatedAtMillis the watch last reported applying, epoch millis; null when unreported. */
    val lastWatchAppliedAtMillis: Long? = null,
    val lastPublishedEventCount: Int = 0,
)

/** Pure decision for a watch-originated delete op, unit-tested without Android providers. */
internal sealed interface WatchDeletePlan {
    data object RefuseReadOnly : WatchDeletePlan

    data object DeleteSeries : WatchDeletePlan

    data class UpdateRdate(val rdateValue: String?) : WatchDeletePlan

    data class UpdateDemotedEvent(val updated: Event) : WatchDeletePlan

    data class UpdateExdate(val exdateValue: String) : WatchDeletePlan
}

/**
 * Decides how to apply a watch delete for [event] in [calendar] at occurrence [startMillis].
 * - Refuses read-only or unknown calendars (`!calendar.canModify`).
 * - Excludes a single occurrence for recurring events when [startMillis] > 0 (matching
 *   `CalendarViewModel.deleteEventInstance`: stripping RDATE or adding EXDATE).
 * - Deletes the whole row for one-off events or legacy ops with `startMillis <= 0L`.
 */
internal fun planWatchDelete(
    event: Event,
    calendar: Calendar?,
    startMillis: Long,
): WatchDeletePlan {
    if (calendar == null || !calendar.canModify) return WatchDeletePlan.RefuseReadOnly
    if (!event.isRecurring || startMillis <= 0L) return WatchDeletePlan.DeleteSeries
    val zone =
        if (event.allDay) {
            TimeZone.UTC
        } else {
            runCatching { TimeZone.of(event.timezone) }.getOrDefault(TimeZone.UTC)
        }
    val instanceDate = Instant.fromEpochMilliseconds(startMillis).toLocalDateTime(zone).date
    if (event.rdate.contains(instanceDate)) {
        val updated = event.withoutRdate(instanceDate)
        return if (updated.isRecurring) {
            WatchDeletePlan.UpdateRdate(updated.rdateColumnValue())
        } else {
            WatchDeletePlan.UpdateDemotedEvent(updated)
        }
    }
    val exdateStr =
        (event.exdate + instanceDate).distinct().joinToString(",") { date ->
            if (event.allDay) {
                date.toIcalBasic()
            } else {
                date.toIcalUtcDateTime(event.startDateTimeDisplay.time, zone)
            }
        }
    return WatchDeletePlan.UpdateExdate(exdateStr)
}

/**
 * Phone side of the wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports, the
 * snapshot is a data item, and the watch's request-sync is a message
 * handled here while this process lives.
 *
 * "Watch app absent / no watch / watch without the companion" is a
 * normal state ([WearSyncState.companionPresent] = false), never a crash.
 * There is no Play-services listener service: a sync request arriving
 * while the phone app is dead waits until it next runs, and the snapshot
 * republishes on conduit Connected and on calendar changes.
 */
class WearCalendarSync private constructor(context: Context) {

    companion object {
        private const val TAG = "WearCalendarSync"
        const val DEFAULT_BOUND_PUBLISH_TIMEOUT_MS = 7_000L

        @Volatile
        private var instance: WearCalendarSync? = null

        /** The process-wide sync (ViewModel must agree on one). */
        fun get(context: Context): WearCalendarSync = instance ?: synchronized(this) {
            instance ?: WearCalendarSync(context.applicationContext).also { instance = it }
        }
    }

    private val appContext = context.applicationContext
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(WearSyncState())
    val state: StateFlow<WearSyncState> = _state.asStateFlow()

    private val _externalMutations =
        MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** Fires after a watch-originated provider write so live phone UI reloads immediately. */
    val externalMutations: SharedFlow<Unit> = _externalMutations.asSharedFlow()

    private val listener = object : WearLinkListener {
        override fun onData(path: String, body: ByteArray) {
            if (path != WearCalendarProtocol.WATCH_STATE_PATH) return
            val watchState = runCatching {
                WearCalendarProtocol.json.decodeFromString<WearWatchState>(body.decodeToString())
            }.getOrNull() ?: return
            _state.update {
                it.copy(
                    lastWatchAppliedAtMillis = watchState.appliedGeneratedAtMillis
                        .takeIf { applied -> applied > 0L },
                )
            }
        }

        override fun onMessage(path: String, body: ByteArray) {
            if (path.endsWith("/open-on-phone")) {
                OpenOnPhoneLauncher.launch(
                    appContext,
                    com.vayunmathur.calendar.MainActivity::class.java,
                    body.decodeToString(),
                )
                return
            }
            if (path == WearCalendarProtocol.OP_PATH) {
                val op = runCatching {
                    WearCalendarProtocol.json.decodeFromString<WearCalendarOp>(body.decodeToString())
                }.getOrNull() ?: return
                if (op.kind == WearCalendarOp.OP_DELETE_EVENT && op.eventId != 0L) {
                    scope.launch { deleteEvent(op.eventId, op.startMillis) }
                }
                return
            }
            if (path != WearCalendarProtocol.REQUEST_SYNC_PATH) return
            scope.launch { publishSnapshot() }
        }
    }

    // Conduit appId = first path segment of the calendar paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node = WearLinkClientNode(
        appContext,
        ConduitProtocol.routeKey(WearCalendarProtocol.SNAPSHOT_PATH),
        listener,
    )

    private val collectorStarted = AtomicBoolean(false)
    private val pendingPublish = AtomicReference<Job?>(null)
    private val publishMutex = Mutex()

    fun start() {
        if (FormFactor.isWatch(appContext)) return
        if (collectorStarted.compareAndSet(false, true)) {
            scope.launch {
                node.state.collect { linkState ->
                    val present = linkState is WearLinkState.Connected
                    val wasPresent = _state.value.companionPresent
                    _state.update {
                        it.copy(
                            companionPresent = wearCompanionPresent(if (present) listOf("peer") else emptyList()),
                        )
                    }
                    if (present && !wasPresent) syncNow()
                }
            }
        }
        node.start()
    }

    /** Calendar data changed: republish shortly, coalescing bursts (imports, bulk edits). */
    fun onCalendarChanged() {
        if (FormFactor.isWatch(appContext)) return
        start()
        if (node.state.value is WearLinkState.NotInstalled) return
        val job =
            scope.launch {
                delay(1_000)
                awaitBoundAndPublish()
            }
        pendingPublish.getAndSet(job)?.cancel()
    }

    /** Manual sync from Settings; publishes even when presence is stale/unknown. */
    fun syncNow() {
        if (FormFactor.isWatch(appContext)) return
        scope.launch { awaitBoundAndPublish() }
    }

    /**
     * Start the conduit client if needed, wait up to [timeoutMs] for the service
     * binding to connect, and publish the current snapshot. Used by
     * [ConduitSyncTriggerReceiver] inside `goAsync()` so the broadcast does not
     * finish before the snapshot reaches the conduit.
     */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = DEFAULT_BOUND_PUBLISH_TIMEOUT_MS): Boolean {
        if (FormFactor.isWatch(appContext)) return false
        start()
        if (!node.awaitBound(timeoutMs)) {
            Log.status(TAG, "conduit bind did not complete within ${timeoutMs}ms")
            return false
        }
        return publishSnapshot()
    }

    /** Build the bounded snapshot from the provider and publish it as a data item. */
    suspend fun publishSnapshot(): Boolean =
        publishMutex.withLock {
            val snapshot = withContext(Dispatchers.IO) { buildSnapshot() } ?: return@withLock false
            val sent = node.putData(
                WearCalendarProtocol.SNAPSHOT_PATH,
                WearCalendarProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            )
            if (sent) {
                _state.update {
                    it.copy(
                        lastPublishedAtMillis = snapshot.generatedAtMillis,
                        lastPublishedEventCount = snapshot.events.size,
                    )
                }
            } else {
                Log.status(TAG, "publish snapshot not delivered (conduit link not connected)")
            }
            sent
        }

    /**
     * Delete one event or single recurring occurrence as the phone UI does,
     * refusing read-only calendars, then reconcile reminders, refresh widgets,
     * notify live phone views, and republish so the watch converges.
     */
    internal suspend fun deleteEvent(
        eventId: Long,
        startMillis: Long = 0L,
    ): Boolean {
        val mutated =
            withContext(Dispatchers.IO) {
                if (!hasCalendarPermissions(writeRequired = true)) {
                    Log.status(TAG, "watch delete skipped: calendar permissions missing")
                    return@withContext false
                }
                if (!isStorageUnlocked()) {
                    Log.status(TAG, "watch delete skipped: user storage locked")
                    return@withContext false
                }
                val events = Event.queryAllEventsOrNull(appContext) ?: return@withContext false
                val calendars = Calendar.queryAllCalendarsOrNull(appContext) ?: return@withContext false
                val event = events.find { it.id == eventId } ?: return@withContext false
                val calendar = calendars.find { it.id == event.calendarID }
                when (val plan = planWatchDelete(event, calendar, startMillis)) {
                    WatchDeletePlan.RefuseReadOnly -> {
                        Log.status(TAG, "watch delete refused: read-only calendar for event $eventId")
                        false
                    }
                    WatchDeletePlan.DeleteSeries -> {
                        runCatching {
                            appContext.contentResolver.delete(
                                CalendarContract.Events.CONTENT_URI,
                                "${CalendarContract.Events._ID} = ?",
                                arrayOf(eventId.toString()),
                            ) > 0
                        }.onFailure { Log.status(TAG, "watch delete series failed: ${it.message}") }
                            .getOrDefault(false)
                    }
                    is WatchDeletePlan.UpdateRdate -> {
                        runCatching {
                            appContext.contentResolver.update(
                                CalendarContract.Events.CONTENT_URI,
                                ContentValues().apply {
                                    put(CalendarContract.Events.RDATE, plan.rdateValue)
                                },
                                "${CalendarContract.Events._ID} = ?",
                                arrayOf(eventId.toString()),
                            ) > 0
                        }.onFailure { Log.status(TAG, "watch delete rdate failed: ${it.message}") }
                            .getOrDefault(false)
                    }
                    is WatchDeletePlan.UpdateDemotedEvent -> {
                        runCatching {
                            appContext.contentResolver.update(
                                CalendarContract.Events.CONTENT_URI,
                                plan.updated.toContentValues(plan.updated.calendarID),
                                "${CalendarContract.Events._ID} = ?",
                                arrayOf(eventId.toString()),
                            ) > 0
                        }.onFailure { Log.status(TAG, "watch demote event failed: ${it.message}") }
                            .getOrDefault(false)
                    }
                    is WatchDeletePlan.UpdateExdate -> {
                        runCatching {
                            appContext.contentResolver.update(
                                CalendarContract.Events.CONTENT_URI,
                                ContentValues().apply {
                                    put(CalendarContract.Events.EXDATE, plan.exdateValue)
                                },
                                "${CalendarContract.Events._ID} = ?",
                                arrayOf(eventId.toString()),
                            ) > 0
                        }.onFailure { Log.status(TAG, "watch delete exdate failed: ${it.message}") }
                            .getOrDefault(false)
                    }
                }
            }
        if (mutated) {
            withContext(Dispatchers.IO) {
                try {
                    ReminderScheduler.reconcileAll(appContext)
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.status(TAG, "watch delete reminder reconcile failed: ${expected.message}")
                }
                try {
                    CalendarGlanceWidget().updateAll(appContext)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort widget refresh.
                }
                try {
                    CalendarMonthGlanceWidget().updateAll(appContext)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort widget refresh.
                }
            }
            _externalMutations.tryEmit(Unit)
        }
        publishSnapshot()
        return mutated
    }

    private fun hasCalendarPermissions(writeRequired: Boolean = false): Boolean {
        val hasRead =
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_CALENDAR,
            ) == PackageManager.PERMISSION_GRANTED
        if (!hasRead) return false
        if (!writeRequired) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.WRITE_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isStorageUnlocked(): Boolean =
        runCatching {
            appContext.getSystemService(UserManager::class.java)?.isUserUnlocked != false
        }.getOrDefault(true)

    internal fun buildSnapshot(
        now: Instant = Clock.System.now(),
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): WearCalendarSnapshot? {
        if (!hasCalendarPermissions()) {
            Log.status(TAG, "build snapshot skipped: READ_CALENDAR not granted")
            return null
        }
        if (!isStorageUnlocked()) {
            Log.status(TAG, "build snapshot skipped: user storage locked")
            return null
        }
        return runCatching {
            val today = now.toLocalDateTime(zone).date
            val windowStart = today.atStartOfDayIn(zone)
            val windowEnd = windowStart + WearCalendarProtocol.WINDOW_DAYS.days
            // Widen query start to UTC midnight of today so zero-duration all-day
            // events (stored at UTC midnight) are not missed west of UTC where
            // local midnight falls later than UTC midnight.
            val utcTodayStart = today.atStartOfDayIn(TimeZone.UTC)
            val queryStart = if (utcTodayStart < windowStart) utcTodayStart else windowStart
            val instances = Instance.queryInstancesOrNull(appContext, queryStart, windowEnd)
                ?: return null
            val events = Event.queryAllEventsOrNull(appContext) ?: return null
            val calendars = Calendar.queryAllCalendarsOrNull(appContext) ?: return null
            val eventsById = events.associateBy { it.id }
            val calendarsById = calendars.associateBy { it.id }
            val candidates = instances.mapNotNull { instance ->
                val event = eventsById[instance.eventID] ?: return@mapNotNull null
                val calendar = calendarsById[event.calendarID]
                if (calendar != null && !calendar.visible) return@mapNotNull null
                WearCalendarEvent(
                    eventId = instance.eventID,
                    title = instance.eventTitle,
                    location = event.location,
                    description = event.description,
                    calendarName = calendar?.displayName.orEmpty(),
                    color = instance.color,
                    startMillis = instance.begin,
                    endMillis = instance.end,
                    allDay = instance.allDay,
                    timezone = instance.timezone,
                    canModify = calendar?.canModify ?: false,
                    isRecurring = event.isRecurring || instance.rrule != null,
                )
            }
            buildWearSnapshot(
                candidates = candidates,
                generatedAtMillis = now.toEpochMilliseconds(),
                windowStartMillis = windowStart.toEpochMilliseconds(),
                windowEndMillis = windowEnd.toEpochMilliseconds(),
            )
        }.onFailure { Log.status(TAG, "build snapshot failed: ${it.message}") }.getOrNull()
    }
}
