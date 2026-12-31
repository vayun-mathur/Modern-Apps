package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.room3.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.clock.MainActivity
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockDatabase
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.service.AlarmSoundService
import com.vayunmathur.library.ui.RINGTONE_SILENT
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Tests for the interactive foreground alarm banner, ringing notification actions,
 * and [AlarmActionReceiver] dismiss/snooze handling (#1042).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmBannerNotificationTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val repo: ClockRepository get() = ClockRepository.get(ctx)
    private val nm: NotificationManager get() = ctx.getSystemService(NotificationManager::class.java)
    private val am: AlarmManager get() = ctx.getSystemService(AlarmManager::class.java)

    @Before
    fun setUp() {
        FakeAndroidKeyStore.install()
        resetClockRepository()
        synchronized(databases) {
            runCatching { databases[ClockDatabase::class]?.close() }
            databases[ClockDatabase::class] =
                Room
                    .inMemoryDatabaseBuilder<ClockDatabase>(ctx.applicationContext)
                    .allowMainThreadQueries()
                    .build()
        }
        createNotificationChannels(ctx)
        runBlocking {
            repo.getAllAlarms().forEach { repo.deleteAlarm(it) }
        }
    }

    @After
    fun tearDown() {
        resetClockRepository()
        synchronized(databases) {
            runCatching { databases[ClockDatabase::class]?.close() }
            databases.remove(ClockDatabase::class)
        }
    }

    private fun resetClockRepository() {
        runCatching {
            val field = ClockRepository::class.java.getDeclaredField("instance")
            field.isAccessible = true
            field.set(null, null)
        }
    }

    private fun assertRingActions(
        notification: Notification,
        alarmId: Long,
    ) {
        val actions = notification.actions
        assertNotNull(actions, "ringing notification must expose Snooze and Dismiss actions")
        assertEquals(2, actions.size, "expected Snooze and Dismiss actions")

        val snoozeAction = actions.firstOrNull { it.title == ctx.getString(R.string.action_snooze) }
        val dismissAction = actions.firstOrNull { it.title == ctx.getString(R.string.action_dismiss) }
        assertNotNull(snoozeAction, "Snooze action missing")
        assertNotNull(dismissAction, "Dismiss action missing")

        val snoozeShadow = shadowOf(snoozeAction.actionIntent)
        assertTrue(snoozeShadow.isBroadcastIntent, "Snooze action must broadcast to AlarmActionReceiver")
        assertEquals(AlarmActionReceiver::class.java.name, snoozeShadow.savedIntent.component?.className)
        assertEquals(AlarmActionReceiver.ACTION_SNOOZE, snoozeShadow.savedIntent.action)
        assertEquals(alarmId, snoozeShadow.savedIntent.getLongExtra("ALARM_ID", -1L))

        val dismissShadow = shadowOf(dismissAction.actionIntent)
        assertTrue(dismissShadow.isBroadcastIntent, "Dismiss action must broadcast to AlarmActionReceiver")
        assertEquals(AlarmActionReceiver::class.java.name, dismissShadow.savedIntent.component?.className)
        assertEquals(AlarmActionReceiver.ACTION_DISMISS, dismissShadow.savedIntent.action)
        assertEquals(alarmId, dismissShadow.savedIntent.getLongExtra("ALARM_ID", -1L))

        val contentShadow = shadowOf(notification.contentIntent)
        assertNotEquals(snoozeShadow.requestCode, dismissShadow.requestCode)
        assertNotEquals(contentShadow.requestCode, snoozeShadow.requestCode)
        assertNotEquals(contentShadow.requestCode, dismissShadow.requestCode)
    }

    @Test
    fun alarmSoundServiceOnCreatePostsClickableNotificationWithDismiss() {
        val controller = Robolectric.buildService(AlarmSoundService::class.java).create()
        val service = controller.get()
        val notification = shadowOf(service).lastForegroundNotification
        assertNotNull(notification, "onCreate must post foreground notification")
        assertEquals(AlarmSoundService.NOTIFICATION_ID, shadowOf(service).lastForegroundNotificationId)
        assertEquals(ALARM_CHANNEL_ID, notification.channelId)
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)

        val contentIntent = notification.contentIntent
        assertNotNull(contentIntent, "onCreate notification must already be clickable")
        val contentShadow = shadowOf(contentIntent)
        assertTrue(contentShadow.isActivityIntent)
        assertEquals(MainActivity::class.java.name, contentShadow.savedIntent.component?.className)

        val actions = notification.actions
        assertNotNull(actions)
        assertEquals(1, actions.size)
        assertEquals(ctx.getString(R.string.action_dismiss), actions[0].title)
        val dismissShadow = shadowOf(actions[0].actionIntent)
        assertTrue(dismissShadow.isBroadcastIntent)
        assertEquals(AlarmActionReceiver::class.java.name, dismissShadow.savedIntent.component?.className)
        assertEquals(AlarmActionReceiver.ACTION_DISMISS, dismissShadow.savedIntent.action)

        controller.destroy()
    }

    @Test
    fun alarmSoundServiceOnStartCommandPostsInteractiveBannerWithIntentsActionsAndLabel() {
        val alarmId = 42L
        val controller = Robolectric.buildService(AlarmSoundService::class.java).create()
        val service = controller.get()
        val startIntent =
            Intent(ctx, AlarmSoundService::class.java).apply {
                putExtra("ALARM_ID", alarmId)
                putExtra(AlarmScheduler.EXTRA_LABEL, "Morning Standup")
            }
        service.onStartCommand(startIntent, 0, 1)

        val notification = shadowOf(service).lastForegroundNotification
        assertNotNull(notification, "onStartCommand must update foreground notification")
        assertEquals(ALARM_CHANNEL_ID, notification.channelId)
        assertEquals("Morning Standup", notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        val contentIntent = notification.contentIntent
        assertNotNull(contentIntent, "foreground banner must have contentIntent")
        val contentShadow = shadowOf(contentIntent)
        assertTrue(contentShadow.isActivityIntent)
        assertEquals(AlarmActivity::class.java.name, contentShadow.savedIntent.component?.className)
        assertEquals(alarmId, contentShadow.savedIntent.getLongExtra("ALARM_ID", -1L))

        val fullScreenIntent = notification.fullScreenIntent
        assertNotNull(fullScreenIntent, "foreground banner must have fullScreenIntent")
        val fsShadow = shadowOf(fullScreenIntent)
        assertEquals(AlarmActivity::class.java.name, fsShadow.savedIntent.component?.className)
        assertEquals(alarmId, fsShadow.savedIntent.getLongExtra("ALARM_ID", -1L))

        assertRingActions(notification, alarmId)
        controller.destroy()
    }

    @Test
    fun alarmSoundServiceLoadsLabelFromRoomWhenIntentLabelIsBlank() {
        val id =
            runBlocking {
                repo.upsertAlarm(
                    Alarm(
                        time = LocalTime(7, 15),
                        name = "Doctor Appointment",
                        enabled = true,
                        days = 0,
                        ringtoneUri = RINGTONE_SILENT,
                        vibrate = false,
                    ),
                )
            }
        val controller = Robolectric.buildService(AlarmSoundService::class.java).create()
        val service = controller.get()
        service.onStartCommand(Intent(ctx, AlarmSoundService::class.java).putExtra("ALARM_ID", id), 0, 1)

        awaitWithMainIdle("foreground notification updated with label from Room") {
            shadowOf(nm)
                .getNotification(AlarmSoundService.NOTIFICATION_ID)
                ?.extras
                ?.getCharSequence(Notification.EXTRA_TEXT)
                ?.toString() == "Doctor Appointment"
        }

        val updated = shadowOf(nm).getNotification(AlarmSoundService.NOTIFICATION_ID)
        assertNotNull(updated)
        assertRingActions(updated, id)
        controller.destroy()
    }

    @Test
    fun alarmReceiverNotificationHasIntentsActionsAndPassesLabelToService() {
        val alarmId =
            runBlocking {
                repo.upsertAlarm(
                    Alarm(
                        time = LocalTime(8, 0),
                        name = "Gym",
                        enabled = true,
                        days = 0,
                    ),
                )
            }
        val intent =
            Intent(ctx, AlarmReceiver::class.java).apply {
                putExtra("ALARM_ID", alarmId)
                putExtra(AlarmScheduler.EXTRA_LABEL, "Gym")
                putExtra(AlarmScheduler.EXTRA_GRADUAL_SECONDS, 0)
            }
        AlarmReceiver().onReceive(ctx, intent)

        val notification = shadowOf(nm).getNotification(ALARM_RING_NOTIFICATION_ID)
        assertNotNull(notification, "ring notification should be posted")
        assertNotNull(notification.contentIntent)
        assertNotNull(notification.fullScreenIntent)
        assertEquals(
            alarmId,
            shadowOf(notification.contentIntent).savedIntent.getLongExtra("ALARM_ID", -1L),
        )
        assertEquals(
            alarmId,
            shadowOf(notification.fullScreenIntent).savedIntent.getLongExtra("ALARM_ID", -1L),
        )
        assertRingActions(notification, alarmId)

        val startedService = shadowOf(app).nextStartedService
        assertNotNull(startedService, "AlarmSoundService should be started")
        assertEquals(AlarmSoundService::class.java.name, startedService.component?.className)
        assertEquals(alarmId, startedService.getLongExtra("ALARM_ID", -1L))
        assertEquals("Gym", startedService.getStringExtra(AlarmScheduler.EXTRA_LABEL))
    }

    @Test
    fun alarmReceiverSilentAlarmNotificationHasSnoozeAndDismissActions() {
        val alarmId =
            runBlocking {
                repo.upsertAlarm(
                    Alarm(
                        time = LocalTime(9, 0),
                        name = "Silent Reminder",
                        enabled = true,
                        days = 0,
                        ringtoneUri = RINGTONE_SILENT,
                    ),
                )
            }
        val intent =
            Intent(ctx, AlarmReceiver::class.java).apply {
                putExtra("ALARM_ID", alarmId)
                putExtra(AlarmScheduler.EXTRA_LABEL, "Silent Reminder")
                putExtra(AlarmScheduler.EXTRA_RINGTONE_URI, RINGTONE_SILENT)
            }
        AlarmReceiver().onReceive(ctx, intent)

        val notification = shadowOf(nm).getNotification(ALARM_RING_NOTIFICATION_ID)
        assertNotNull(notification)
        assertEquals(ALARM_CHANNEL_ID, notification.channelId)
        assertRingActions(notification, alarmId)
    }

    @Test
    fun alarmActionDismissStopsServiceCancelsBothNotificationsClearsSnoozeAndFinishesActivity() {
        val snoozedTarget = Instant.parse("2026-11-16T12:00:00Z")
        val alarmId =
            runBlocking {
                repo.upsertAlarm(
                    Alarm(
                        time = LocalTime(7, 0),
                        name = "Wake",
                        enabled = true,
                        days = 0,
                        snoozedUntil = snoozedTarget,
                    ),
                )
            }
        val alarm = runBlocking { repo.getAlarm(alarmId) }
        runBlocking {
            AlarmScheduler.scheduleSnoozeAt(ctx, repo, alarm, snoozedTarget.toEpochMilliseconds())
        }
        assertTrue(shadowOf(am).scheduledAlarms.isNotEmpty(), "precondition: snooze armed")

        nm.notify(ALARM_RING_NOTIFICATION_ID, Notification.Builder(ctx, ALARM_CHANNEL_ID).build())
        nm.notify(AlarmSoundService.NOTIFICATION_ID, Notification.Builder(ctx, ALARM_CHANNEL_ID).build())

        val scenario =
            ActivityScenario.launch<AlarmActivity>(
                Intent(ctx, AlarmActivity::class.java).putExtra("ALARM_ID", alarmId),
            )
        shadowOf(app).clearStartedServices()

        AlarmActionReceiver().onReceive(
            ctx,
            Intent(ctx, AlarmActionReceiver::class.java).apply {
                action = AlarmActionReceiver.ACTION_DISMISS
                putExtra("ALARM_ID", alarmId)
            },
        )

        val stopped = shadowOf(app).nextStoppedService
        assertNotNull(stopped, "ACTION_DISMISS must stop AlarmSoundService")
        assertEquals(AlarmSoundService::class.java.name, stopped.component?.className)
        assertNull(shadowOf(nm).getNotification(ALARM_RING_NOTIFICATION_ID))
        assertNull(shadowOf(nm).getNotification(AlarmSoundService.NOTIFICATION_ID))

        awaitWithMainIdle("snoozedUntil cleared and AlarmActivity finished") {
            var activityFinishing = false
            scenario.onActivity { activityFinishing = it.isFinishing }
            val clearedInDb = runBlocking { repo.getAlarm(alarmId).snoozedUntil == null }
            activityFinishing && clearedInDb
        }

        assertTrue(
            shadowOf(am).scheduledAlarms.none { it.triggerAtMs == snoozedTarget.toEpochMilliseconds() },
            "pending snooze must be cancelled on dismiss",
        )
        assertNull(runBlocking { repo.getAlarm(alarmId).snoozedUntil })
        scenario.close()
    }

    @Test
    fun alarmActionDismissWithUnknownIdStillStopsServiceCancelsNotificationsAndFinishesActivity() {
        val alarmId =
            runBlocking {
                repo.upsertAlarm(Alarm(time = LocalTime(6, 30), name = "Early", enabled = true, days = 0))
            }
        nm.notify(ALARM_RING_NOTIFICATION_ID, Notification.Builder(ctx, ALARM_CHANNEL_ID).build())
        nm.notify(AlarmSoundService.NOTIFICATION_ID, Notification.Builder(ctx, ALARM_CHANNEL_ID).build())

        val scenario =
            ActivityScenario.launch<AlarmActivity>(
                Intent(ctx, AlarmActivity::class.java).putExtra("ALARM_ID", alarmId),
            )

        AlarmActionReceiver().onReceive(
            ctx,
            Intent(ctx, AlarmActionReceiver::class.java).apply {
                action = AlarmActionReceiver.ACTION_DISMISS
                putExtra("ALARM_ID", -1L)
            },
        )

        val stopped = shadowOf(app).nextStoppedService
        assertNotNull(stopped)
        assertEquals(AlarmSoundService::class.java.name, stopped.component?.className)
        assertNull(shadowOf(nm).getNotification(ALARM_RING_NOTIFICATION_ID))
        assertNull(shadowOf(nm).getNotification(AlarmSoundService.NOTIFICATION_ID))

        awaitWithMainIdle("open AlarmActivity finishes on fallback dismiss") {
            var finishing = false
            scenario.onActivity { finishing = it.isFinishing }
            finishing
        }
        scenario.close()
    }

    @Test
    fun alarmActionSnoozeStopsServiceCancelsNotificationsSchedulesSnoozeAndFinishesActivity() {
        val alarmId =
            runBlocking {
                repo.upsertAlarm(
                    Alarm(
                        time = LocalTime(7, 30),
                        name = "Commute",
                        enabled = false,
                        days = 0,
                        snoozeMinutes = 10,
                    ),
                )
            }
        nm.notify(ALARM_RING_NOTIFICATION_ID, Notification.Builder(ctx, ALARM_CHANNEL_ID).build())
        nm.notify(AlarmSoundService.NOTIFICATION_ID, Notification.Builder(ctx, ALARM_CHANNEL_ID).build())

        val scenario =
            ActivityScenario.launch<AlarmActivity>(
                Intent(ctx, AlarmActivity::class.java).putExtra("ALARM_ID", alarmId),
            )

        AlarmActionReceiver().onReceive(
            ctx,
            Intent(ctx, AlarmActionReceiver::class.java).apply {
                action = AlarmActionReceiver.ACTION_SNOOZE
                putExtra("ALARM_ID", alarmId)
            },
        )

        val stopped = shadowOf(app).nextStoppedService
        assertNotNull(stopped, "ACTION_SNOOZE must stop AlarmSoundService")
        assertEquals(AlarmSoundService::class.java.name, stopped.component?.className)
        assertNull(shadowOf(nm).getNotification(ALARM_RING_NOTIFICATION_ID))
        assertNull(shadowOf(nm).getNotification(AlarmSoundService.NOTIFICATION_ID))

        awaitWithMainIdle("snooze scheduled in AlarmManager, persisted in Room, and activity finished") {
            var activityFinishing = false
            scenario.onActivity { activityFinishing = it.isFinishing }
            val persisted = runBlocking { repo.getAlarm(alarmId) }
            activityFinishing && persisted.snoozedUntil != null && shadowOf(am).scheduledAlarms.isNotEmpty()
        }

        val persisted = runBlocking { repo.getAlarm(alarmId) }
        assertNotNull(persisted.snoozedUntil, "snoozedUntil must be persisted in Room")
        assertFalse(persisted.enabled, "snoozing must not re-enable a disabled one-shot alarm")

        val armed = shadowOf(am).scheduledAlarms.single()
        val armedIntent = shadowOf(armed.operation).savedIntent
        assertEquals(alarmId, armedIntent.getLongExtra("ALARM_ID", -1L))
        assertTrue(armedIntent.getBooleanExtra(AlarmScheduler.EXTRA_IS_SNOOZE, false))
        assertEquals("Commute", armedIntent.getStringExtra(AlarmScheduler.EXTRA_LABEL))
        scenario.close()
    }

    @Test
    fun alarmActionSnoozeWithoutAlarmIdIsIgnored() {
        AlarmActionReceiver().onReceive(
            ctx,
            Intent(ctx, AlarmActionReceiver::class.java).apply {
                action = AlarmActionReceiver.ACTION_SNOOZE
            },
        )
        assertTrue(shadowOf(am).scheduledAlarms.isEmpty())
    }

    @Test
    fun alarmActionReceiverIsRegisteredNonExportedAndDirectBootAware() {
        val receiverInfo =
            ctx.packageManager.getReceiverInfo(
                ComponentName(ctx, AlarmActionReceiver::class.java),
                0,
            )
        assertFalse(receiverInfo.exported, "AlarmActionReceiver must not be exported")
        assertTrue(receiverInfo.directBootAware, "AlarmActionReceiver must be directBootAware")
    }
}
