package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.ArmAttempt
import com.vayunmathur.clock.domain.ArmedAlarmRecord
import com.vayunmathur.clock.domain.ArmedSnoozeRecord
import com.vayunmathur.clock.domain.WatchStopwatch
import com.vayunmathur.clock.domain.WatchTimer
import com.vayunmathur.clock.service.ClockTileService
import com.vayunmathur.clock.service.WearRingService
import com.vayunmathur.clock.service.clockTileSnapshot
import com.vayunmathur.clock.sync.ConduitSyncTriggerHandler
import com.vayunmathur.clock.sync.ConduitSyncTriggerReceiver
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchAlarmAndBootRegressionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        WearClockStore.resetForTest()
        WearLinkBridge.resetForTest()
        shadowOf(ctx.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
    }

    @After
    fun tearDown() {
        WearLinkBridge.resetForTest()
        WearClockStore.resetForTest()
    }

    @Test
    fun oneShotSnoozeSurvivesPhonePostFireDisableSnapshotButCancelsOnDeleteOrEdit() {
        val now = 1_767_592_800_000L // 2026-01-05T06:00:00Z
        val snoozeTrigger = now + 5 * 60_000L
        val oneShot = WearClockAlarm(alarmId = 101L, label = "Wake", hour = 6, minute = 0, daysMask = 0, enabled = true)
        assertTrue(WatchAlarmScheduler.scheduleSnooze(ctx, 101L, "Wake", 5, now) is ArmAttempt.Armed)
        val activeSnooze =
            ArmedSnoozeRecord(
                alarmId = 101L,
                label = "Wake",
                triggerMillis = snoozeTrigger,
                hour = 6,
                minute = 0,
                daysMask = 0,
                exact = true,
            )

        // Phone's own alarm-fire snapshot arrives with the one-shot disabled (same time/days).
        val afterDisable =
            WatchAlarmScheduler.reconcile(
                context = ctx,
                snapshot =
                    WearClockSnapshot(
                        generatedAtMillis = 2_000L,
                        alarms = listOf(oneShot.copy(enabled = false)),
                    ),
                previouslyArmedIds = listOf(101L),
                nowMillis = now + 1_000L,
                activeSnoozes = listOf(activeSnooze),
            )
        assertEquals(1, afterDisable.armedSnoozes.size, "one-shot disable must NOT cancel active snooze")
        val alarmManager = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        assertTrue(
            alarmManager.scheduledAlarms.any { it.triggerAtMs == snoozeTrigger },
            "snooze alarm must remain scheduled in AlarmManager",
        )

        // Editing the alarm's time MUST cancel the snooze.
        val afterEdit =
            WatchAlarmScheduler.reconcile(
                context = ctx,
                snapshot =
                    WearClockSnapshot(
                        generatedAtMillis = 3_000L,
                        alarms = listOf(oneShot.copy(hour = 7, enabled = true)),
                    ),
                previouslyArmedIds = listOf(101L),
                nowMillis = now + 2_000L,
                activeSnoozes = afterDisable.armedSnoozes,
            )
        assertTrue(afterEdit.armedSnoozes.isEmpty(), "editing alarm time must cancel snooze")

        // Deleting the alarm MUST also cancel an active snooze.
        WatchAlarmScheduler.scheduleSnooze(ctx, 101L, "Wake", 5, now)
        val afterDelete =
            WatchAlarmScheduler.reconcile(
                context = ctx,
                snapshot = WearClockSnapshot(generatedAtMillis = 4_000L, alarms = emptyList()),
                previouslyArmedIds = listOf(101L),
                nowMillis = now + 3_000L,
                activeSnoozes = listOf(activeSnooze),
            )
        assertTrue(afterDelete.armedSnoozes.isEmpty(), "deleting alarm must cancel snooze")
    }

    @Test
    fun firedOneShotIsNotPhantomArmedOnBootOrTimeChangeUntilNewSnapshot() {
        val store = WearClockStore.get(ctx)
        val oneShot =
            WearClockAlarm(
                alarmId = 202L,
                label = "Flight",
                hour = 7,
                minute = 0,
                daysMask = 0,
                enabled = true,
            )
        val snapshot = WearClockSnapshot(generatedAtMillis = 5_000L, alarms = listOf(oneShot))
        store.setSnapshot(snapshot)
        store.setArming(
            armed = listOf(ArmedAlarmRecord(202L, 9_999_999_999_000L, exact = true, snapshotGeneration = 5_000L)),
            failures = emptyList(),
        )

        // Simulate the one-shot alarm firing on the watch.
        WatchAlarmReceiver().onReceive(
            ctx,
            Intent(ctx, WatchAlarmReceiver::class.java).apply {
                putExtra(WatchAlarmScheduler.EXTRA_ALARM_ID, 202L)
                putExtra(WatchAlarmScheduler.EXTRA_LABEL, "Flight")
                putExtra(WatchAlarmScheduler.EXTRA_IS_SNOOZE, false)
            },
        )
        assertTrue(202L in store.state.value.firedOneShotIdsFor(5_000L))
        assertTrue(
            store.state.value.armedRecords
                .isEmpty(),
        )

        // TIME_CHANGED and BOOT_COMPLETED for the same snapshot generation must NOT phantom-arm it.
        WearBootReceiver().onReceive(ctx, Intent(Intent.ACTION_TIME_CHANGED))
        assertTrue(
            store.state.value.armedRecords
                .isEmpty(),
            "TIME_CHANGED must skip fired one-shot",
        )

        WearBootReceiver().onReceive(ctx, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertTrue(
            store.state.value.armedRecords
                .isEmpty(),
            "LOCKED_BOOT_COMPLETED must skip fired one-shot",
        )

        // A newer snapshot (user re-enabled the alarm on the phone) clears fired IDs and arms it.
        val newerSnapshot = WearClockSnapshot(generatedAtMillis = 6_000L, alarms = listOf(oneShot))
        val applied = runBlocking { WearLinkBridge.applySnapshot(ctx, newerSnapshot) }
        assertTrue(applied)
        assertEquals(
            listOf(202L),
            store.state.value.armedRecords
                .map { it.alarmId },
        )
    }

    @Test
    fun bootReceiverRestoresPendingSnoozeAndRebasesTimerAndStopwatchOnWallClock() {
        val store = WearClockStore.get(ctx)
        val futureSnooze = 4_102_444_800_000L // 2100-01-01T00:00:00Z (far future)
        val alarm =
            WearClockAlarm(
                alarmId = 303L,
                label = "Standup",
                hour = 9,
                minute = 0,
                daysMask = 0,
                enabled = false,
            )
        store.setSnapshot(WearClockSnapshot(generatedAtMillis = 1_000L, alarms = listOf(alarm)))
        store.upsertSnooze(
            ArmedSnoozeRecord(
                alarmId = 303L,
                label = "Standup",
                triggerMillis = futureSnooze,
                hour = 9,
                minute = 0,
                daysMask = 0,
                exact = true,
            ),
        )
        // Expired timer (wall start far in the past, tiny startElapsed = 1ms < post-boot elapsed).
        val expiredTimer =
            WatchTimer(
                id = 404L,
                label = "Tea",
                totalMillis = 60_000L,
                remainingMillis = 60_000L,
                startWallMillis = 1_000_000L,
                startElapsedMillis = 1L,
                running = true,
            )
        store.upsertTimer(expiredTimer)
        // Running stopwatch with tiny pre-boot startElapsed = 1ms.
        store.setStopwatch(
            WatchStopwatch(
                running = true,
                bankedMillis = 10_000L,
                startWallMillis = 1_000_000L,
                startElapsedMillis = 1L,
            ),
        )

        WearBootReceiver().onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED))

        // Snooze must be re-armed in AlarmManager.
        val alarmManager = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        assertTrue(
            alarmManager.scheduledAlarms.any { it.triggerAtMs == futureSnooze },
            "boot must restore pending snooze",
        )
        // Expired timer must be marked finished (using wall clock, not post-boot elapsed!).
        val timerAfter =
            store.state.value.timers
                .first { it.id == 404L }
        assertTrue(timerAfter.finished)
        assertFalse(timerAfter.running)
        assertEquals(0L, timerAfter.remainingMillis)

        // Running stopwatch must have banked wall-clock elapsed (> 10_000L) and re-anchored.
        val swAfter = store.state.value.stopwatch
        assertTrue(swAfter.running)
        assertTrue(swAfter.bankedMillis > 1_000_000L, "stopwatch should bank wall delta on boot")
        assertNotNull(swAfter.startElapsedMillis)
    }

    @Test
    fun watchRingNotifierPostsInsistentUsageAlarmNotificationAndStartsRingService() {
        WatchRingNotifier.show(ctx, RingKind.ALARM, 505L, "Morning", vibrate = true)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val channel = nm.getNotificationChannel(WatchRingNotifier.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(AudioAttributes.USAGE_ALARM, channel.audioAttributes.usage)
        assertTrue(channel.shouldVibrate())

        val noVibChannel = nm.getNotificationChannel(WatchRingNotifier.CHANNEL_NO_VIBRATE_ID)
        assertNotNull(noVibChannel)
        assertFalse(noVibChannel.shouldVibrate())

        val posted = shadowOf(nm).getNotification(WatchRingNotifier.RING_NOTIFICATION_ID)
        assertNotNull(posted)
        assertTrue((posted.flags and Notification.FLAG_INSISTENT) != 0, "fallback notification must be insistent")
        assertNotNull(posted.fullScreenIntent)

        val startedService =
            shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
                .nextStartedService
        assertNotNull(startedService)
        assertEquals(WearRingService::class.java.name, startedService.component?.className)
        assertEquals(true, startedService.getBooleanExtra(WatchRingNotifier.EXTRA_VIBRATE, false))

        WatchRingNotifier.dismiss(ctx, 505L)
        assertEquals(null, shadowOf(nm).getNotification(WatchRingNotifier.RING_NOTIFICATION_ID))
    }

    @Test
    fun storeRejectsOlderSnapshotAndConduitReceiverIgnoresWatch() {
        val store = WearClockStore.get(ctx)
        assertTrue(store.setSnapshot(WearClockSnapshot(generatedAtMillis = 5_000L)))
        assertFalse(store.setSnapshot(WearClockSnapshot(generatedAtMillis = 4_999L)))
        assertEquals(5_000L, store.state.value.snapshot.generatedAtMillis)

        val staleApplied =
            runBlocking {
                WearLinkBridge.applySnapshot(ctx, WearClockSnapshot(generatedAtMillis = 3_000L))
            }
        assertFalse(staleApplied)
        assertEquals(5_000L, store.state.value.snapshot.generatedAtMillis)

        // ConduitSyncTriggerReceiver must be a no-op on watch hardware.
        val intent =
            Intent(ConduitSync.ACTION).putExtra(
                ConduitSync.EXTRA_APP_ID,
                ConduitSyncTriggerHandler.APP_ID,
            )
        ConduitSyncTriggerReceiver().onReceive(ctx, intent)
    }

    @Test
    fun malformedWireAlarmFailsCleanlyInSchedulerAndTile() {
        val bad = WearClockAlarm(alarmId = 999L, hour = 25, minute = 75, daysMask = 0x80, enabled = true)
        val attempt = WatchAlarmScheduler.schedule(ctx, bad, 1_767_592_800_000L)
        assertTrue(attempt is ArmAttempt.Failed)

        val tile = clockTileSnapshot(listOf(bad), 1_767_592_800_000L, ZoneId.of("UTC"))
        assertEquals("No alarms", tile.primary)
        assertEquals("com.vayunmathur.clock.MainActivity", ClockTileService.LAUNCH_ACTIVITY_NAME)
    }
}
