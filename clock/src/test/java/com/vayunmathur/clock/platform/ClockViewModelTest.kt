package com.vayunmathur.clock.platform

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.

import android.app.Application
import android.content.Intent
import android.provider.AlarmClock
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.junit.runner.RunWith
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.Before
import org.robolectric.RobolectricTestRunner
import com.vayunmathur.testsupport.awaitWithMainIdle
import com.vayunmathur.testsupport.awaitValueBlocking
import kotlinx.coroutines.flow.combine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Clock

/** Tests for [ClockViewModel]: default alarms, intent dispatch, stopwatch and DAO passthrough. */
@RunWith(RobolectricTestRunner::class)
class ClockViewModelTest {

    class OtherViewModel(app: Application) : androidx.lifecycle.AndroidViewModel(app)
    @Before fun setUp() = FakeAndroidKeyStore.install()


    private val app: Application
        get() = ApplicationProvider.getApplicationContext<Context>() as Application

    private fun vm() = ClockViewModel(app, ClockRepository.get(app))

    private fun timer(name: String) = Timer(
        isRunning = false, name = name, remainingStartTime = Clock.System.now(),
        remainingLength = 3.minutes, totalLength = 3.minutes,
    )

    @Test
    fun buildDefaultAlarmUsesDefaults() {
        val alarm = vm().buildDefaultAlarm(LocalTime(6, 45), "gym", 0b101)
        assertEquals(LocalTime(6, 45), alarm.time)
        assertEquals("gym", alarm.name)
        assertTrue(alarm.enabled)
        assertEquals(0b101, alarm.days)
        assertTrue(alarm.vibrate)
    }

    @Test
    fun timerRemainingClampsAndCountsDown() {
        val now = Clock.System.now()
        val paused = Timer(false, "p", now, 5.minutes, 5.minutes)
        assertEquals(5.minutes, timerRemaining(paused, now))
        val running = Timer(true, "r", now - 90.seconds, 5.minutes, 5.minutes)
        val remaining = timerRemaining(running, now)
        assertTrue(remaining in 3.minutes..4.minutes, "remaining=$remaining")
        val overdue = Timer(true, "o", now - 10.minutes, 5.minutes, 5.minutes)
        assertEquals(kotlin.time.Duration.ZERO, timerRemaining(overdue, now))
    }

    @Test
    fun handleIntentNullAndUnknown() {
        val vm = vm()
        assertNull(vm.handleIncomingIntent(null))
        assertNull(vm.handleIncomingIntent(Intent("com.example.WHATEVER")))
    }

    @Test
    fun handleShowAlarmsRoutesToAlarmTab() {
        assertEquals(Route.Alarm, vm().handleIncomingIntent(Intent(AlarmClock.ACTION_SHOW_ALARMS)))
    }

    @Test
    fun handleSetAlarmWithoutSkipUiReturnsDialogRoute() {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, 7)
            putExtra(AlarmClock.EXTRA_MINUTES, 15)
            putExtra(AlarmClock.EXTRA_MESSAGE, "wake up")
            putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, arrayListOf(2, 4))
        }
        val route = vm().handleIncomingIntent(intent)
        assertTrue(route is Route.NewAlarmDialog, "route=$route")
        route as Route.NewAlarmDialog
        assertEquals(7, route.hour)
        assertEquals(15, route.minutes)
        assertEquals("wake up", route.message)
        assertEquals(arrayListOf(2, 4), route.days)
        assertFalse(route.skipUi)
    }

    @Test
    fun handleSetTimerReturnsDialogRoute() {
        val vm = vm()
        val uiIntent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, 300)
            putExtra(AlarmClock.EXTRA_MESSAGE, "tea")
        }
        val route = vm.handleIncomingIntent(uiIntent)
        assertTrue(route is Route.NewTimerDialog && route.lengthSeconds == 300 && route.message == "tea")
    }

    @Test
    fun stopwatchToggleLapReset() {
        val vm = vm()
        // Stopwatch state is persisted in DataStore and shared across tests in this
        // process; start from a clean reset rather than assuming a fresh state.
        vm.resetStopwatch()
        assertFalse(vm.stopwatchRunning.value)
        vm.toggleStopwatch()
        assertTrue(vm.stopwatchRunning.value)
        vm.addLap()
        assertEquals(1, vm.lapTimes.value.size)
        vm.toggleStopwatch()
        assertFalse(vm.stopwatchRunning.value)
        vm.resetStopwatch()
        assertTrue(vm.lapTimes.value.isEmpty())
        assertEquals(kotlin.time.Duration.ZERO, vm.stopwatchCountingTime.value)
    }

    @Test
    fun stopwatchReflectsExternalWritesWhileAlive() {
        val vm = vm()
        vm.resetStopwatch()
        // resetStopwatch persists asynchronously; wait for the store itself
        // (not just the in-memory state) so the external writes below cannot
        // interleave with the reset's still-landing edits.
        val ds = DataStoreUtils.getInstance(app)
        // Terminal persisted tuple after reset (separate DataStore edits).
        awaitValueBlocking(
            combine(
                ds.booleanFlow(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, true),
                ds.longFlow(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, -1L),
                ds.stringFlow(StopwatchActionReceiver.KEY_STOPWATCH_LAPS),
            ) { running, total, laps -> !running && total == 0L && laps.isEmpty() },
        ) { it }
        awaitWithMainIdle("vm settled after reset") { !vm.stopwatchRunning.value && vm.lapTimes.value.isEmpty() }
        // Simulate StopwatchActionReceiver acting on the notification while
        // this ViewModel (and its activity) stays alive.
        runBlocking {
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, 65_000L)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START, Clock.System.now().toEpochMilliseconds())
            ds.setString(StopwatchActionReceiver.KEY_STOPWATCH_LAPS, "1000,2000")
            ds.setBoolean(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, true)
        }
        awaitWithMainIdle("vm observes external start") { vm.stopwatchRunning.value && vm.lapTimes.value.size == 2 }
        runBlocking {
            ds.setBoolean(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, false)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, 0L)
            ds.setString(StopwatchActionReceiver.KEY_STOPWATCH_LAPS, "")
        }
        awaitWithMainIdle("vm observes external stop") { !vm.stopwatchRunning.value && vm.lapTimes.value.isEmpty() }
    }

    @Test
    fun citiesLoadFromAssets() {
        val vm = vm()
        awaitValueBlocking(vm.cities) { it != null }
        assertTrue(vm.cities.value!!.isNotEmpty())
    }

    @Test
    fun hasLoadedStartsFalseBeforeDataEmits() {
        assertFalse(vm().hasLoaded.value)
    }

    @Test
    fun factoryCreatesAndRejects() {
        val factory = ClockViewModelFactory(app, ClockRepository.get(app))
        assertTrue(factory.create(ClockViewModel::class.java) is ClockViewModel)
        val error = runCatching { factory.create(OtherViewModel::class.java) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException, "error=$error")
    }
}
