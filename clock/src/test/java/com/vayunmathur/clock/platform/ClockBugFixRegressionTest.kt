package com.vayunmathur.clock.platform

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock that BootReceiver, AlarmReceiver, and TimerActionReceiver read internally, so future/expired branches keep their meaning.

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import androidx.room3.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockDatabase
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.ArmedSnoozeRecord
import com.vayunmathur.clock.domain.WatchTimer
import com.vayunmathur.clock.intents.SetAlarmIntent
import com.vayunmathur.clock.intents.SetTimerIntent
import com.vayunmathur.clock.service.AlarmSoundService
import com.vayunmathur.clock.service.WearRingService
import com.vayunmathur.clock.service.WearRingServiceState
import com.vayunmathur.clock.service.clockTileSnapshot
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.clock.ui.WearRingActivity
import com.vayunmathur.clock.ui.components.sendTimerNotification
import com.vayunmathur.library.intents.clock.SetAlarmData
import com.vayunmathur.library.intents.clock.SetTimerData
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.databases
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClockBugFixRegressionTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val repo: ClockRepository get() = ClockRepository.get(ctx)
    private val nm: NotificationManager get() = ctx.getSystemService(NotificationManager::class.java)
    private val am: AlarmManager get() = ctx.getSystemService(AlarmManager::class.java)

    @Before
    fun setUp() {
        FakeAndroidKeyStore.install()
        WearClockStore.resetForTest()
        WearLinkBridge.resetForTest()
        shadowOf(ctx.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, false)
        runCatching {
            val field = ClockRepository::class.java.getDeclaredField("instance")
            field.isAccessible = true
            field.set(null, null)
        }
        synchronized(databases) {
            runCatching { databases[ClockDatabase::class]?.close() }
            databases[ClockDatabase::class] =
                Room.inMemoryDatabaseBuilder<ClockDatabase>(ctx.applicationContext)
                    .allowMainThreadQueries()
                    .build()
        }
        createNotificationChannels(ctx)
        runBlocking {
            repo.getAllTimers().forEach { repo.deleteTimer(it) }
            repo.getAllAlarms().forEach { repo.deleteAlarm(it) }
        }
    }

    @After
    fun tearDown() {
        WearLinkBridge.resetForTest()
        WearClockStore.resetForTest()
        runCatching {
            val field = ClockRepository::class.java.getDeclaredField("instance")
            field.isAccessible = true
            field.set(null, null)
        }
        synchronized(databases) {
            runCatching { databases[ClockDatabase::class]?.close() }
            databases.remove(ClockDatabase::class)
        }
    }

    @Test
    fun bootReceiverRearmsSnoozedDisabledOneShotAlarm() {
        // Persisted Room Instants store whole-second epoch precision.
        val futureSnooze = Instant.fromEpochSeconds(Clock.System.now().epochSeconds + 600L)
        val id = runBlocking {
            repo.upsertAlarm(
                Alarm(
                    time = LocalTime(7, 0),
                    name = "OneShotSnoozed",
                    enabled = false,
                    days = 0,
                    snoozedUntil = futureSnooze,
                ),
            )
        }

        BootReceiver().onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED))

        awaitWithMainIdle("snooze re-armed on boot") {
            shadowOf(am).scheduledAlarms.any {
                it.triggerAtMs == futureSnooze.toEpochMilliseconds()
            }
        }
        val persisted = runBlocking { repo.getAlarm(id) }
        assertFalse(persisted.enabled)
        assertNotNull(persisted.snoozedUntil)
    }

    @Test
    fun bootReceiverCompletesExpiredTimerIgnoringSmallPreBootMonotonicAnchor() {
        val now = Clock.System.now()
        val id = runBlocking {
            repo.upsertTimer(
                Timer(
                    isRunning = true,
                    name = "ExpiredAcrossReboot",
                    remainingStartTime = now - 10.minutes,
                    remainingLength = 1.minutes,
                    totalLength = 1.minutes,
                    // Smaller than post-boot elapsedRealtime so naive monotonic check would misread it.
                    remainingStartElapsedRealtime = 1L,
                ),
            )
        }

        BootReceiver().onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED))

        awaitWithMainIdle("expired timer completed using wall clock on boot") {
            runCatching {
                val t = runBlocking { repo.getTimer(id) }
                !t.isRunning && t.remainingLength == Duration.ZERO
            }.getOrDefault(false)
        }
        val after = runBlocking { repo.getTimer(id) }
        assertFalse(after.isRunning)
        assertEquals(Duration.ZERO, after.remainingLength)
        assertNull(after.remainingStartElapsedRealtime)
    }

    @Test
    fun bootReceiverHandlesExactAlarmPermissionStateChanged() {
        runBlocking {
            repo.upsertAlarm(Alarm(LocalTime(23, 59), "ExactUpgrade", enabled = true, days = 0))
        }
        BootReceiver().onReceive(
            ctx,
            Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
        )
        awaitWithMainIdle("alarm re-armed on exact permission change") {
            shadowOf(am).scheduledAlarms.isNotEmpty()
        }
        assertTrue(shadowOf(am).scheduledAlarms.isNotEmpty())
    }

    @Test
    fun scheduleSnoozeAtDoesNotClobberConcurrentOneShotDisable() = runBlocking {
        val id = repo.upsertAlarm(Alarm(LocalTime(7, 0), "Morning", enabled = true, days = 0))
        val staleCopy = repo.getAlarm(id)
        // Simulate AlarmReceiver disabling the fired one-shot alarm concurrently.
        repo.upsertAlarm(staleCopy.copy(enabled = false))

        val snoozeTrigger = (Clock.System.now() + 5.minutes).toEpochMilliseconds()
        AlarmScheduler.scheduleSnoozeAt(ctx, repo, staleCopy, snoozeTrigger)

        val after = repo.getAlarm(id)
        assertFalse(after.enabled, "snoozing with a stale Alarm copy must not re-enable a fired one-shot alarm")
        assertNotNull(after.snoozedUntil)
        assertEquals(snoozeTrigger / 1000L, after.snoozedUntil!!.toEpochMilliseconds() / 1000L)
    }

    @Test
    fun timerReceiverDoesNotResurrectDeletedTimer() {
        val id = runBlocking {
            repo.upsertTimer(Timer(true, "Gone", Clock.System.now(), 1.minutes, 1.minutes))
        }
        runBlocking { repo.deleteTimer(repo.getTimer(id)) }

        TimerReceiver().onReceive(
            ctx,
            Intent(ctx, TimerReceiver::class.java).apply {
                putExtra("timer_id", id)
                putExtra("timer_name", "Gone")
            },
        )
        awaitWithMainIdle("timer receiver settled") {
            shadowOf(nm).getNotification(id.hashCode()) == null
        }
        assertTrue(runBlocking { repo.getAllTimers() }.isEmpty(), "deleted timer must not be resurrected")
    }

    @Test
    fun timerActionResumeIgnoresAlreadyRunningAndRestartsCompletedTimer() {
        val pastStart = Clock.System.now() - 2.minutes
        val runningId = runBlocking {
            repo.upsertTimer(Timer(true, "Running", pastStart, 5.minutes, 5.minutes))
        }
        val completedId = runBlocking {
            repo.upsertTimer(Timer(false, "Done", pastStart, Duration.ZERO, 3.minutes))
        }

        TimerActionReceiver().onReceive(
            ctx,
            Intent(TimerActionReceiver.ACTION_RESUME).apply { putExtra("timer_id", runningId) },
        )
        TimerActionReceiver().onReceive(
            ctx,
            Intent(TimerActionReceiver.ACTION_RESUME).apply { putExtra("timer_id", completedId) },
        )

        awaitWithMainIdle("completed timer restarted via resume action") {
            runCatching { runBlocking { repo.getTimer(completedId) }.isRunning }.getOrDefault(false)
        }
        val runningAfter = runBlocking { repo.getTimer(runningId) }
        assertEquals(
            pastStart.epochSeconds,
            runningAfter.remainingStartTime.epochSeconds,
            "duplicate resume on a running timer must not reset its start anchor",
        )
        val completedAfter = runBlocking { repo.getTimer(completedId) }
        assertTrue(completedAfter.isRunning)
        assertEquals(3.minutes, completedAfter.remainingLength)
    }

    @Test
    fun sendTimerNotificationDoesNotScheduleAlarmWhenPaused() {
        val paused = Timer(false, "Paused", Clock.System.now(), 2.minutes, 2.minutes, id = 555L)
        sendTimerNotification(ctx, paused, isStarting = true)
        assertNotNull(shadowOf(nm).getNotification(555L.hashCode()))
        assertTrue(
            shadowOf(am).scheduledAlarms.isEmpty(),
            "a paused timer must not arm an AlarmManager finish broadcast",
        )
    }

    @Test
    fun watchTimerReceiverIgnoresPausedAndDeletedTimers() {
        shadowOf(ctx.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val store = WearClockStore.get(ctx)
        store.upsertTimer(
            WatchTimer(id = 81L, label = "Paused", totalMillis = 60_000L, remainingMillis = 30_000L, running = false),
        )
        WatchTimerReceiver().onReceive(
            ctx,
            Intent(ctx, WatchTimerReceiver::class.java).apply {
                putExtra(WatchTimerScheduler.EXTRA_TIMER_ID, 81L)
                putExtra(WatchTimerScheduler.EXTRA_LABEL, "Paused")
            },
        )
        WatchTimerReceiver().onReceive(
            ctx,
            Intent(ctx, WatchTimerReceiver::class.java).apply {
                putExtra(WatchTimerScheduler.EXTRA_TIMER_ID, 999L)
                putExtra(WatchTimerScheduler.EXTRA_LABEL, "Deleted")
            },
        )
        assertNull(
            shadowOf(nm).getNotification(WatchRingNotifier.RING_NOTIFICATION_ID),
            "paused or deleted watch timers must not ring",
        )
    }

    @Test
    fun clockTileSnapshotShowsActiveSnoozeEvenWhenOneShotDisabled() {
        val zone = ZoneId.of("UTC")
        val fixedNow = LocalDateTime.of(2026, 1, 5, 6, 0).atZone(zone).toInstant().toEpochMilli()
        val snooze = ArmedSnoozeRecord(
            alarmId = 10L,
            label = "Wake",
            triggerMillis = fixedNow + 5 * 60_000L,
            hour = 6,
            minute = 0,
            daysMask = 0,
        )
        val disabledAlarm = WearClockAlarm(alarmId = 10L, label = "Wake", hour = 6, minute = 0, enabled = false)
        val tile = clockTileSnapshot(
            alarms = listOf(disabledAlarm),
            nowMillis = fixedNow,
            zone = zone,
            armedSnoozes = listOf(snooze),
        )
        assertEquals("6:05 AM", tile.primary)
        assertEquals("Wake", tile.secondary)
        assertEquals(5 * 60_000L, tile.freshnessMillis)
    }

    @Test
    fun wearBootReceiverHandlesExactAlarmPermissionStateChanged() {
        shadowOf(ctx.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val store = WearClockStore.get(ctx)
        val alarm = WearClockAlarm(alarmId = 71L, label = "Sync", hour = 23, minute = 59, enabled = true)
        store.setSnapshot(WearClockSnapshot(generatedAtMillis = 1_000L, alarms = listOf(alarm)))

        WearBootReceiver().onReceive(
            ctx,
            Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
        )
        assertEquals(listOf(71L), store.state.value.armedRecords.map { it.alarmId })
    }

    @Test
    fun worldClockCitiesFlowDoesNotHangWhenUnset() = runBlocking {
        val ds = DataStoreUtils.getInstance(ctx)
        ds.removeKeys(listOf("time_zones_order"))
        val emitted = withTimeout(2_000L) { WorldClockCities.flow(ds).first() }
        assertEquals(emptyList(), emitted)
        assertEquals(emptyList(), WorldClockCities.get(ds))
    }

    @Test
    fun intentValidationRejectsNonPositiveTimersAndInvalidAlarmTimes() {
        val vm = ClockViewModel(ctx as android.app.Application, repo)
        val zeroTimer = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, 0)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        }
        val route = vm.handleIncomingIntent(zeroTimer)
        assertTrue(route is Route.NewTimerDialog && route.lengthSeconds == null)

        val setAlarm = Robolectric.buildActivity(SetAlarmIntent::class.java).create().get()
        assertFailsWith<IllegalArgumentException> {
            runBlocking { setAlarm.performCalculation(SetAlarmData(hour = 25, minute = 0, label = "bad")) }
        }
        val setTimer = Robolectric.buildActivity(SetTimerIntent::class.java).create().get()
        assertFailsWith<IllegalArgumentException> {
            runBlocking { setTimer.performCalculation(SetTimerData(seconds = 0, label = "bad")) }
        }
    }

    @Test
    fun alarmSoundServiceCreatesChannelBeforeForegroundAndHandlesDuplicateAlarmId() {
        nm.deleteNotificationChannel(ALARM_CHANNEL_ID)
        val controller = Robolectric.buildService(AlarmSoundService::class.java).create()
        assertNotNull(nm.getNotificationChannel(ALARM_CHANNEL_ID))
        val service = controller.get()
        val intent = Intent(ctx, AlarmSoundService::class.java).putExtra("ALARM_ID", 33L)
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(intent, 0, 1))
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(intent, 0, 2))
        controller.destroy()
    }

    @Test
    fun wearRingServiceStopActionFinishesOpenWearRingActivity() {
        val ringIntent = Intent(ctx, WearRingActivity::class.java).apply {
            putExtra(WatchRingNotifier.EXTRA_KIND, RingKind.TIMER.name)
            putExtra(WatchRingNotifier.EXTRA_ID, 44L)
            putExtra(WatchRingNotifier.EXTRA_LABEL, "Tea")
        }
        val scenario = ActivityScenario.launch<WearRingActivity>(ringIntent)
        val serviceController = Robolectric.buildService(WearRingService::class.java).create()
        serviceController.get().onStartCommand(WearRingService.stopIntent(ctx), 0, 1)
        assertTrue(WearRingService.state.value is WearRingServiceState.Dismissed)
        awaitWithMainIdle("WearRingActivity finishes on service dismiss") {
            var finished = false
            scenario.onActivity { finished = it.isFinishing }
            finished
        }
        serviceController.destroy()
        scenario.close()
    }
}
