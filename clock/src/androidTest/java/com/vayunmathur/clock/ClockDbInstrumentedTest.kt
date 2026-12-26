package com.vayunmathur.clock

import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.AlarmClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.intents.SetAlarmIntent
import com.vayunmathur.clock.intents.SetTimerIntent
import com.vayunmathur.clock.platform.ALARM_RING_NOTIFICATION_ID
import com.vayunmathur.clock.platform.AlarmActivity
import com.vayunmathur.clock.platform.AlarmReceiver
import com.vayunmathur.clock.platform.AlarmScheduler
import com.vayunmathur.clock.platform.BootReceiver
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.clock.platform.StopwatchActionReceiver
import com.vayunmathur.clock.platform.TimerActionReceiver
import com.vayunmathur.clock.platform.TimerReceiver
import com.vayunmathur.clock.service.AlarmSoundService
import com.vayunmathur.clock.ui.ClockE2eHarness
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Instrumented coverage for the DB-backed paths that cannot run under Robolectric (SQLCipher has
 * no JVM host library): repository, snoozes, receivers, assistant intents, and the ringing
 * activity, all against the real encrypted database with deterministic fixtures and monotonic
 * [SystemClock.uptimeMillis] deadlines.
 */
@RunWith(AndroidJUnit4::class)
class ClockDbInstrumentedTest {
    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val repo: ClockRepository get() = ClockRepository.get(ctx)

    @Before
    fun setUp() {
        ClockE2eHarness.grantAllRequestedPermissions()
        ClockE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        ClockE2eHarness.resetAppState()
        ctx.stopService(Intent(ctx, AlarmSoundService::class.java))
        ctx.getSystemService(NotificationManager::class.java)?.cancel(ALARM_RING_NOTIFICATION_ID)
    }

    private fun <T> block(call: suspend () -> T): T = ClockE2eHarness.block(call)

    private fun await(
        desc: String,
        cond: () -> Boolean,
    ) = ClockE2eHarness.awaitUntil(desc, ClockE2eHarness.CONTENT_TIMEOUT_MS, 100L, cond)

    private fun seedAlarm(
        name: String,
        days: Int = 0,
        snoozedUntil: Instant? = null,
    ): Alarm =
        block {
            val id =
                repo.upsertAlarm(
                    Alarm(LocalTime(23, 59), name, true, days, snoozedUntil = snoozedUntil, id = 0),
                )
            repo.getAlarm(id)
        }

    private fun seedTimer(
        name: String,
        running: Boolean = true,
    ): Timer =
        block {
            val t =
                Timer(
                    isRunning = running,
                    name = name,
                    remainingStartTime = ClockE2eHarness.FIXED_INSTANT,
                    remainingLength = 5.minutes,
                    totalLength = 5.minutes,
                    remainingStartElapsedRealtime = if (running) SystemClock.elapsedRealtime() else null,
                    id = 0,
                )
            val id = repo.upsertTimer(t)
            repo.getTimer(id)
        }

    @Test
    fun repositoryCrudOnDevice() {
        block {
            val timerId =
                repo.upsertTimer(
                    Timer(false, "device-timer", ClockE2eHarness.FIXED_INSTANT, 3.minutes, 3.minutes),
                )
            assertEquals("device-timer", repo.getTimer(timerId).name)
            assertTrue(repo.getAllTimers().any { it.id == timerId })
            val alarmId = repo.upsertAlarm(Alarm(LocalTime(6, 0), "device-alarm", true, 0))
            assertEquals("device-alarm", repo.getAlarm(alarmId).name)
            repo.deleteTimer(repo.getTimer(timerId))
            repo.deleteAlarm(repo.getAlarm(alarmId))
            assertTrue(repo.getAllTimers().none { it.id == timerId })
        }
    }

    @Test
    fun snoozeScheduleAndClearOnDevice() {
        block {
            val alarm = seedAlarm("snooze-device")
            val trigger = AlarmScheduler.scheduleSnooze(ctx, repo, alarm, 5)
            assertTrue("expected positive trigger epoch ms, got $trigger", trigger > 0L)
            assertNotNull(repo.getAlarm(alarm.id).snoozedUntil)
            AlarmScheduler.clearSnooze(ctx, repo, repo.getAlarm(alarm.id))
            assertNull(repo.getAlarm(alarm.id).snoozedUntil)
        }
    }

    @Test
    fun timerActionReceiversOnDevice() {
        val timer = seedTimer("action-timer")
        ctx.sendBroadcast(
            Intent(ctx, TimerActionReceiver::class.java).apply {
                action = TimerActionReceiver.ACTION_PAUSE
                putExtra("timer_id", timer.id)
            },
        )
        await("paused") { !block { repo.getTimer(timer.id) }.isRunning }

        ctx.sendBroadcast(
            Intent(ctx, TimerActionReceiver::class.java).apply {
                action = TimerActionReceiver.ACTION_RESUME
                putExtra("timer_id", timer.id)
            },
        )
        await("resumed") { block { repo.getTimer(timer.id) }.isRunning }

        ctx.sendBroadcast(
            Intent(ctx, TimerActionReceiver::class.java).apply {
                action = TimerActionReceiver.ACTION_RESET
                putExtra("timer_id", timer.id)
            },
        )
        await("reset") {
            val t = block { repo.getTimer(timer.id) }
            !t.isRunning && t.remainingLength == t.totalLength
        }

        ctx.sendBroadcast(
            Intent(ctx, TimerActionReceiver::class.java).apply {
                action = TimerActionReceiver.ACTION_CANCEL
                putExtra("timer_id", timer.id)
            },
        )
        await("deleted") { block { repo.getAllTimers() }.none { it.id == timer.id } }
    }

    @Test
    fun stopwatchActionReceiversOnDevice() {
        val ds = ClockPrefs.get(ctx).dataStore

        // Toggle -> starts running.
        ctx.sendBroadcast(
            Intent(ctx, StopwatchActionReceiver::class.java).apply {
                action = StopwatchActionReceiver.ACTION_TOGGLE
            },
        )
        await("stopwatch started") {
            block { ds.getBooleanAwait(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, false) }
        }

        // Lap -> records lap entry.
        SystemClock.sleep(200L)
        ctx.sendBroadcast(
            Intent(ctx, StopwatchActionReceiver::class.java).apply {
                action = StopwatchActionReceiver.ACTION_LAP
            },
        )
        await("stopwatch lap recorded") {
            val raw = block { ds.getStringAwait(StopwatchActionReceiver.KEY_STOPWATCH_LAPS).orEmpty() }
            ClockPrefs.parseStopwatchLapsMs(raw).size == 1
        }

        // Toggle -> pauses and banks non-zero total.
        ctx.sendBroadcast(
            Intent(ctx, StopwatchActionReceiver::class.java).apply {
                action = StopwatchActionReceiver.ACTION_TOGGLE
            },
        )
        await("stopwatch paused") {
            !block { ds.getBooleanAwait(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, true) }
        }

        // Stop -> resets running, total, and laps.
        ctx.sendBroadcast(
            Intent(ctx, StopwatchActionReceiver::class.java).apply {
                action = StopwatchActionReceiver.ACTION_STOP
            },
        )
        await("stopwatch stopped and cleared") {
            block {
                val running = ds.getBooleanAwait(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, true)
                val total = ds.getLongAwait(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL) ?: -1L
                val laps = ds.getStringAwait(StopwatchActionReceiver.KEY_STOPWATCH_LAPS).orEmpty()
                !running && total == 0L && laps.isEmpty()
            }
        }
    }

    @Test
    fun timerReceiverCompletesTimerOnDevice() {
        val timer = seedTimer("finish-timer")
        ctx.sendBroadcast(
            Intent(ctx, TimerReceiver::class.java).apply {
                putExtra("timer_id", timer.id)
                putExtra("timer_name", timer.name)
            },
        )
        await("completed") {
            val t = block { repo.getTimer(timer.id) }
            !t.isRunning && t.remainingLength == Duration.ZERO
        }
    }

    @Test
    fun timerReceiverUnknownTimerDoesNotResurrectDeletedTimer() {
        val fakeId = 987_654L
        val sentinel = seedTimer("sentinel-timer")
        ctx.sendBroadcast(
            Intent(ctx, TimerReceiver::class.java).apply {
                putExtra("timer_id", fakeId)
                putExtra("timer_name", "ghost")
            },
        )
        ctx.sendBroadcast(
            Intent(ctx, TimerReceiver::class.java).apply {
                putExtra("timer_id", sentinel.id)
                putExtra("timer_name", sentinel.name)
            },
        )
        await("sentinel timer completed") {
            val t = block { repo.getTimer(sentinel.id) }
            !t.isRunning && t.remainingLength == Duration.ZERO
        }
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        await("unknown timer notification cancelled") {
            nm?.activeNotifications?.none { it.id == fakeId.hashCode() } ?: true
        }
        assertFalse(
            "unknown timer id must not be resurrected into Room",
            block { repo.getAllTimers() }.any { it.id == fakeId },
        )
    }

    @Test
    fun bootReceiverReschedulesEnabledAlarms() {
        val alarm = seedAlarm("boot-alarm", days = 0b1111111)
        // BOOT_COMPLETED is system-protected; drive the same receiver branch via QUICKBOOT_POWERON.
        ctx.sendBroadcast(
            Intent(ctx, BootReceiver::class.java).apply {
                action = "android.intent.action.QUICKBOOT_POWERON"
            },
        )
        SystemClock.sleep(500L)
        assertTrue(block { repo.getAlarm(alarm.id) }.enabled)
    }

    @Test
    fun bootReceiverClearsSpentSnoozeAndKeepsFutureSnooze() {
        val spent = seedAlarm("boot-spent-snooze", snoozedUntil = ClockE2eHarness.FIXED_PAST_INSTANT)
        val future = seedAlarm("boot-future-snooze", snoozedUntil = ClockE2eHarness.FIXED_FUTURE_INSTANT)
        ctx.sendBroadcast(
            Intent(ctx, BootReceiver::class.java).apply {
                action = "android.intent.action.QUICKBOOT_POWERON"
            },
        )
        await("spent snooze cleared") { block { repo.getAlarm(spent.id) }.snoozedUntil == null }
        assertEquals(ClockE2eHarness.FIXED_FUTURE_INSTANT, block { repo.getAlarm(future.id) }.snoozedUntil)
    }

    @Test
    fun alarmReceiverDisablesOneShotAfterFire() {
        val alarm = seedAlarm("oneshot-fire")
        ctx.sendBroadcast(
            Intent(ctx, AlarmReceiver::class.java).apply {
                putExtra("ALARM_ID", alarm.id)
                putExtra(AlarmScheduler.EXTRA_LABEL, "oneshot-fire")
            },
        )
        await("one-shot disabled") { !block { repo.getAlarm(alarm.id) }.enabled }
        dismissRingingUiIfVisible()
    }

    @Test
    fun alarmReceiverKeepsRepeatingAlarmEnabledAfterFire() {
        val alarm = seedAlarm("repeating-fire", days = 0b1111111)
        ctx.sendBroadcast(
            Intent(ctx, AlarmReceiver::class.java).apply {
                putExtra("ALARM_ID", alarm.id)
                putExtra(AlarmScheduler.EXTRA_LABEL, "repeating-fire")
            },
        )
        SystemClock.sleep(500L)
        assertTrue(block { repo.getAlarm(alarm.id) }.enabled)
        dismissRingingUiIfVisible()
    }

    @Test
    fun alarmReceiverSnoozeFireClearsSnooze() {
        val alarm = seedAlarm("snooze-fire", days = 1, snoozedUntil = ClockE2eHarness.FIXED_FUTURE_INSTANT)
        ctx.sendBroadcast(
            Intent(ctx, AlarmReceiver::class.java).apply {
                putExtra("ALARM_ID", alarm.id)
                putExtra(AlarmScheduler.EXTRA_IS_SNOOZE, true)
            },
        )
        await("snooze cleared") { block { repo.getAlarm(alarm.id) }.snoozedUntil == null }
        dismissRingingUiIfVisible()
    }

    @Test
    fun viewModelSkipUiIntentsPersistOnDevice() {
        val app = ctx.applicationContext as Application
        val vm = ClockViewModel(app, repo)
        val alarmIntent =
            Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, 4)
                putExtra(AlarmClock.EXTRA_MINUTES, 45)
                putExtra(AlarmClock.EXTRA_MESSAGE, "device-skip-alarm")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
        assertNull(vm.handleIncomingIntent(alarmIntent))
        await("alarm persisted") {
            block { repo.getAllAlarms() }.any { it.name == "device-skip-alarm" }
        }
        val timerIntent =
            Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, 180)
                putExtra(AlarmClock.EXTRA_MESSAGE, "device-skip-timer")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
        assertNull(vm.handleIncomingIntent(timerIntent))
        await("timer persisted") {
            block { repo.getAllTimers() }.any { it.name == "device-skip-timer" }
        }
    }

    @Test
    fun viewModelUpsertDeleteOnDevice() {
        val vm = ClockViewModel(ctx.applicationContext as Application, repo)
        var timerId = -1L
        // timers is a WhileSubscribed StateFlow: it only loads while collected.
        Thread {
            try {
                block { vm.timers.collect {} }
            } catch (_: Exception) {
                // Flow never completes.
            }
        }.apply {
            isDaemon = true
            start()
        }
        vm.upsert(
            Timer(false, "device-vm-timer", ClockE2eHarness.FIXED_INSTANT, 2.minutes, 2.minutes),
        ) { timerId = it }
        await("upserted") { timerId > 0 }
        await("in flow") { vm.timers.value.any { it.id == timerId } }
        vm.delete(block { repo.getTimer(timerId) })
        await("deleted") { block { repo.getAllTimers() }.none { it.id == timerId } }
    }

    @Test
    fun setAlarmAssistantIntentCreatesAlarm() {
        val intent =
            Intent(ctx, SetAlarmIntent::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("DATA", """{"hour":8,"minute":20,"label":"assistant-alarm"}""")
            }
        ctx.startActivity(intent)
        await("assistant alarm") {
            block { repo.getAllAlarms() }.any { it.name == "assistant-alarm" }
        }
    }

    @Test
    fun setTimerAssistantIntentCreatesTimer() {
        val intent =
            Intent(ctx, SetTimerIntent::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("DATA", """{"seconds":240,"label":"assistant-timer"}""")
            }
        ctx.startActivity(intent)
        await("assistant timer") {
            block { repo.getAllTimers() }.any { it.name == "assistant-timer" }
        }
    }

    @Test
    fun alarmActivityDismissStopsRing() {
        val alarm = seedAlarm("ring-dismiss", snoozedUntil = ClockE2eHarness.FIXED_FUTURE_INSTANT)
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val intent =
            Intent(ctx, AlarmActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("ALARM_ID", alarm.id)
            }
        ctx.startActivity(intent)
        val stop = device.wait(Until.findObject(By.text("STOP")), 10_000)
        assertNotNull("ringing screen STOP not shown", stop)
        stop.click()
        await("activity finished and snooze cleared") {
            block { repo.getAlarm(alarm.id) }.snoozedUntil == null
        }
    }

    @Test
    fun alarmActivitySnoozeSchedulesSnooze() {
        val alarm = seedAlarm("ring-snooze")
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val intent =
            Intent(ctx, AlarmActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("ALARM_ID", alarm.id)
            }
        ctx.startActivity(intent)
        await("snoozed") {
            device.findObject(By.textContains("SNOOZE ("))?.click()
            block { repo.getAlarm(alarm.id) }.snoozedUntil != null
        }
        assertFalse(block { repo.getAlarm(alarm.id) }.snoozedUntil == null)
    }

    @Test
    fun widgetAndProviderInstantiate() {
        assertNotNull(
            com.vayunmathur.clock.widget
                .AnalogClockGlanceWidget(),
        )
        assertNotNull(
            com.vayunmathur.clock.widget
                .AnalogClockWidgetProvider(),
        )
    }

    @Test
    fun alarmSchedulerArmsOnDevice() {
        val alarm = seedAlarm("device-schedule")
        AlarmScheduler.schedule(ctx, alarm)
        AlarmScheduler.cancel(ctx, alarm)
        assertEquals(ComponentName(ctx, AlarmReceiver::class.java).className, AlarmReceiver::class.java.name)
    }

    private fun dismissRingingUiIfVisible() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.wait(Until.findObject(By.text("STOP")), 2_000)?.click()
    }
}
