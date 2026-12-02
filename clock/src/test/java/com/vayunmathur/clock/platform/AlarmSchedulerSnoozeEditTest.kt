package com.vayunmathur.clock.platform

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockRepository
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Regression tests for the stale-snooze bug: editing an alarm cleared
 * `snoozedUntil` in the database and re-armed the ring, but the snooze
 * PendingIntent armed in AlarmManager (on its own request code) was never
 * cancelled, so the snoozed ring still fired at the old time with the ring
 * settings captured when the user snoozed. A reboot masked it only because
 * BootReceiver re-arms snoozes from the (now cleared) database field.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmSchedulerSnoozeEditTest {

    @Before fun setUp() = FakeAndroidKeyStore.install()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val alarmManager get() = ctx.getSystemService(AlarmManager::class.java)

    private fun alarm(snoozedUntil: Instant?) = Alarm(
        time = LocalTime(23, 59),
        name = "wake",
        enabled = true,
        days = 0,
        snoozedUntil = snoozedUntil,
        id = 42,
    )

    private val snoozeTarget = Instant.parse("2026-11-16T12:00:00Z")

    /**
     * Arms the snooze PendingIntent the way the ringing screen does. The
     * persist step after the arm dies on SQLCipher on the host JVM (the
     * documented ceiling in SchedulerAndReceiverDeepTest); the arm itself
     * has already landed in AlarmManager by then.
     */
    private fun armSnooze() {
        runCatching {
            runBlocking {
                AlarmScheduler.scheduleSnoozeAt(
                    ctx,
                    ClockRepository.get(ctx),
                    alarm(snoozeTarget),
                    snoozeTarget.toEpochMilliseconds(),
                )
            }
        }
        assertTrue(
            shadowOf(alarmManager).scheduledAlarms.any {
                it.triggerAtMs == snoozeTarget.toEpochMilliseconds()
            },
            "precondition: snooze should be armed in AlarmManager",
        )
    }

    private fun snoozeArmed(): Boolean =
        shadowOf(alarmManager).scheduledAlarms.any {
            it.triggerAtMs == snoozeTarget.toEpochMilliseconds()
        }

    @Test
    fun reschedulingEditedAlarmWithClearedSnoozeCancelsArmedSnooze() {
        armSnooze()

        // AlarmPage.save(): the edited copy carries snoozedUntil = null and
        // is rescheduled. The armed snooze must not survive it.
        AlarmScheduler.schedule(ctx, alarm(snoozedUntil = null))

        assertFalse(snoozeArmed(), "edited alarm's pending snooze must be cancelled")
        // The ring itself is still armed.
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isNotEmpty())
    }

    @Test
    fun reschedulingAlarmWithPendingSnoozeKeepsArmedSnooze() {
        armSnooze()

        // BootReceiver / AlarmReceiver path: the alarm still records its
        // snooze, so re-arming the ring must not drop it (BootReceiver
        // re-arms the snooze from snoozedUntil right after scheduling).
        AlarmScheduler.schedule(ctx, alarm(snoozedUntil = snoozeTarget))

        assertTrue(snoozeArmed(), "pending snooze must survive a ring reschedule that keeps it")
    }

    @Test
    fun cancelPendingSnoozeDropsArmedSnoozeForDisabledAlarmEdit() {
        armSnooze()

        // AlarmPage.save() on a disabled alarm never calls schedule(), so
        // it cancels the armed snooze explicitly.
        AlarmScheduler.cancelPendingSnooze(ctx, 42)

        assertFalse(snoozeArmed(), "explicit snooze cancel must disarm the snooze")
    }
}
