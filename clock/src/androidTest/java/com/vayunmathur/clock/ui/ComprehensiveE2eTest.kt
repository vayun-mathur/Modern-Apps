package com.vayunmathur.clock.ui

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.platform.AlarmActivity
import com.vayunmathur.clock.platform.WorldClockCities
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Comprehensive effect-based E2E suite covering every user action and app state across Alarm,
 * World Clock, Timer, Stopwatch, and Alarm Settings.
 *
 * Uses UiAutomator polling with deterministic fixed fixtures and monotonic
 * [SystemClock.uptimeMillis] wait deadlines; starts every test from a clean reset baseline.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Before
    fun setUp() {
        ClockE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        ClockE2eHarness.resetAppState()
    }

    @Test
    fun alarm_createToggleRepeatEditSnoozeDelete_fullLifecycle() {
        val device = ClockE2eHarness.launch()
        val repo = ClockE2eHarness.repository()

        // 1. Create alarm from empty state.
        ClockE2eHarness.assertText(device, "Set an alarm")
        ClockE2eHarness.createAlarmViaUi(device, "Morning Standup")
        ClockE2eHarness.awaitUntil("alarm persisted in Room") {
            ClockE2eHarness.block { repo.getAllAlarms() }.any { it.name == "Morning Standup" }
        }

        // 2. Toggle alarm off and back on, verifying persistence across relaunch.
        val initialSwitch = ClockE2eHarness.findCheckableByDesc(device, "Alarm Morning Standup")
        assertNotNull("alarm enable switch missing", initialSwitch)
        assertTrue("newly created alarm should start enabled", initialSwitch!!.isChecked)
        initialSwitch.click()
        ClockE2eHarness.awaitUntil("alarm toggled off") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.enabled == false }
        }
        ClockE2eHarness.relaunch(device)
        val offSwitch = ClockE2eHarness.findCheckableByDesc(device, "Alarm Morning Standup")
        assertNotNull("alarm switch missing after relaunch", offSwitch)
        assertFalse("disabled state must persist across relaunch", offSwitch!!.isChecked)
        offSwitch.click()
        ClockE2eHarness.awaitUntil("alarm toggled back on") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.enabled == true }
        }

        // 3. Repeat weekdays: toggle Monday, Wednesday, Friday on; verify persistence; toggle Wednesday off.
        val expectedMonWedFri = (1 shl 1) or (1 shl 3) or (1 shl 5)
        for (day in listOf("Monday", "Wednesday", "Friday")) {
            val btn = ClockE2eHarness.findCheckableByDesc(device, day)
            assertNotNull("repeat button '$day' missing", btn)
            btn!!.click()
        }
        ClockE2eHarness.awaitUntil("Mon/Wed/Fri repeat bitmask persisted") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.days == expectedMonWedFri }
        }
        ClockE2eHarness.relaunch(device)
        for (day in listOf("Monday", "Wednesday", "Friday")) {
            val btn = ClockE2eHarness.findCheckableByDesc(device, day)
            assertNotNull("repeat button '$day' missing after relaunch", btn)
            assertTrue("repeat '$day' must persist", btn!!.isChecked)
        }
        val wedBtn = ClockE2eHarness.findCheckableByDesc(device, "Wednesday")!!
        wedBtn.click()
        val expectedMonFri = (1 shl 1) or (1 shl 5)
        ClockE2eHarness.awaitUntil("Wednesday removed from repeat bitmask") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.days == expectedMonFri }
        }
        assertFalse(
            "Wednesday should be unchecked",
            ClockE2eHarness.findCheckableByDesc(device, "Wednesday")!!.isChecked,
        )

        // 4. Edit alarm time dialog: open from card top-left, cancel, reopen, confirm OK.
        openAlarmTimePicker(device)
        ClockE2eHarness.assertText(device, "Select time")
        ClockE2eHarness.clickText(device, "Cancel")
        ClockE2eHarness.waitUntilGone(device, By.text("Select time"))

        openAlarmTimePicker(device)
        ClockE2eHarness.assertText(device, "Select time")
        ClockE2eHarness.clickText(device, "OK")
        ClockE2eHarness.waitUntilGone(device, By.text("Select time"))

        // 5. Expand alarm options: edit label, Sound row, Vibrate, Snooze length, Gradual volume.
        ClockE2eHarness.clickClickableByDesc(device, "Expand alarm options")
        ClockE2eHarness.setEditText(device, 0, "Team Sync")
        ClockE2eHarness.awaitUntil("edited alarm label persisted") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.name == "Team Sync" }
        }
        ClockE2eHarness.ensureVisibleAfterEdit(device, "Gradually increase volume")

        assertNotNull("Sound row missing", ClockE2eHarness.waitDescContains(device, "Sound:"))

        val vibrateToggle = ClockE2eHarness.findToggleByText(device, "Vibrate")
        assertNotNull("per-alarm Vibrate toggle missing", vibrateToggle)
        assertTrue("default vibrate should be enabled", vibrateToggle!!.isChecked)
        vibrateToggle.click()
        ClockE2eHarness.awaitUntil("per-alarm vibrate persisted false") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.vibrate == false }
        }

        ClockE2eHarness.clickClickableByDesc(device, "Snooze length:")
        ClockE2eHarness.clickText(device, "15 min")
        ClockE2eHarness.awaitUntil("per-alarm snooze persisted 15 min") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.snoozeMinutes == 15 }
        }
        assertNotNull("updated snooze label missing", ClockE2eHarness.waitDesc(device, "Snooze length: 15 min"))

        ClockE2eHarness.clickClickableByDesc(device, "Gradually increase volume:")
        ClockE2eHarness.clickText(device, "30s")
        ClockE2eHarness.awaitUntil("per-alarm gradual volume persisted 30s") {
            ClockE2eHarness.block { repo.getAllAlarms().singleOrNull()?.gradualVolumeSeconds == 30 }
        }
        assertNotNull(
            "updated gradual volume label missing",
            ClockE2eHarness.waitDesc(device, "Gradually increase volume: 30s"),
        )

        // Collapse, relaunch, re-expand and verify all per-alarm edits persisted.
        ClockE2eHarness.clickClickableByDesc(device, "Collapse alarm options")
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.assertText(device, "Team Sync")
        ClockE2eHarness.clickClickableByDesc(device, "Expand alarm options")
        assertFalse(
            "vibrate off must persist",
            ClockE2eHarness.findToggleByText(device, "Vibrate")!!.isChecked,
        )
        assertNotNull("15 min snooze must persist", ClockE2eHarness.waitDesc(device, "Snooze length: 15 min"))
        assertNotNull(
            "30s gradual volume must persist",
            ClockE2eHarness.waitDesc(device, "Gradually increase volume: 30s"),
        )

        // 6. Snooze and dismiss ringing screen for this alarm (15 min snooze).
        val alarmId = ClockE2eHarness.block { repo.getAllAlarms().single().id }
        val ctx = ClockE2eHarness.targetContext()
        ctx.startActivity(
            Intent(ctx, AlarmActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("ALARM_ID", alarmId)
            },
        )
        ClockE2eHarness.assertText(device, "TEAM SYNC")
        ClockE2eHarness.assertText(device, "STOP")
        ClockE2eHarness.assertText(device, "SNOOZE (15 MIN)")
        ClockE2eHarness.awaitUntil("snooze scheduled from ringing screen") {
            device.findObject(By.text("SNOOZE (15 MIN)"))?.click()
            ClockE2eHarness.block { repo.getAlarm(alarmId).snoozedUntil != null }
        }

        // Re-open ringing screen while snoozed and tap STOP to dismiss & clear snooze.
        ctx.startActivity(
            Intent(ctx, AlarmActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("ALARM_ID", alarmId)
            },
        )
        ClockE2eHarness.clickText(device, "STOP")
        ClockE2eHarness.awaitUntil("STOP cleared snoozedUntil") {
            ClockE2eHarness.block { repo.getAlarm(alarmId).snoozedUntil == null }
        }

        // 7. Delete the alarm and verify empty state returns.
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.assertText(device, "Team Sync")
        ClockE2eHarness.clickClickableByDesc(device, "Delete")
        ClockE2eHarness.awaitUntil("alarm deleted from Room") {
            ClockE2eHarness.block { repo.getAllAlarms().isEmpty() }
        }
        ClockE2eHarness.assertNoText(device, "Team Sync")
        ClockE2eHarness.assertText(device, "Set an alarm")
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun worldClock_searchEmptyClearAddMultipleRemove_persists() {
        val device = ClockE2eHarness.launch()
        val ds = ClockPrefs.get(ClockE2eHarness.targetContext()).dataStore

        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_CLOCK)
        // Main clock face renders live time with ':' separator and Add city FAB.
        ClockE2eHarness.assertTextContains(device, ":")
        ClockE2eHarness.clickClickableByDesc(device, "Add")
        ClockE2eHarness.assertText(device, "Select Cities")

        // Search with zero matches shows empty state, and Clear search restores results.
        ClockE2eHarness.setEditText(device, 0, "zzzznotacity")
        ClockE2eHarness.ensureVisibleAfterEdit(device, "No matching cities")
        ClockE2eHarness.clickClickableByDesc(device, "Clear search")
        ClockE2eHarness.assertNoText(device, "No matching cities")

        // Search and add Anchorage (unique single match in cities.bin).
        ClockE2eHarness.setEditText(device, 0, "Anchorage")
        val anchorageRow = ClockE2eHarness.findToggleByText(device, "Anchorage")
        assertNotNull("Anchorage city row missing", anchorageRow)
        anchorageRow!!.click()
        ClockE2eHarness.awaitUntil("Anchorage selected") {
            ClockE2eHarness.findToggleByText(device, "Anchorage", 1_000L)?.isChecked == true
        }
        ClockE2eHarness.ensureVisibleAfterEdit(device, "Done").click()
        ClockE2eHarness.waitUntilGone(device, By.text("Select Cities"))

        ClockE2eHarness.assertText(device, "Anchorage")
        ClockE2eHarness.assertNoDesc(device, "Reorder Anchorage")

        // Survives relaunch.
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_CLOCK)
        ClockE2eHarness.assertText(device, "Anchorage")

        // Add second city (Seattle) and verify both rows + reorder drag handles appear.
        ClockE2eHarness.clickClickableByDesc(device, "Add")
        ClockE2eHarness.assertText(device, "Select Cities")
        ClockE2eHarness.setEditText(device, 0, "Seattle")
        val seattleRow = ClockE2eHarness.findToggleByText(device, "Seattle")
        assertNotNull("Seattle city row missing", seattleRow)
        seattleRow!!.click()
        ClockE2eHarness.awaitUntil("Seattle selected") {
            ClockE2eHarness.findToggleByText(device, "Seattle", 1_000L)?.isChecked == true
        }
        ClockE2eHarness.ensureVisibleAfterEdit(device, "Done").click()
        ClockE2eHarness.waitUntilGone(device, By.text("Select Cities"))

        ClockE2eHarness.assertText(device, "Anchorage")
        ClockE2eHarness.assertText(device, "Seattle")
        assertNotNull("Reorder handle for Anchorage missing", ClockE2eHarness.waitDesc(device, "Reorder Anchorage"))
        assertNotNull("Reorder handle for Seattle missing", ClockE2eHarness.waitDesc(device, "Reorder Seattle"))

        // Remove Anchorage (pinned at top of Select Cities) and verify Seattle stays without reorder handle.
        ClockE2eHarness.clickClickableByDesc(device, "Add")
        ClockE2eHarness.assertText(device, "Select Cities")
        ClockE2eHarness.clickText(device, "Anchorage")
        ClockE2eHarness.clickText(device, "Done")
        ClockE2eHarness.waitUntilGone(device, By.text("Select Cities"))

        ClockE2eHarness.assertNoText(device, "Anchorage")
        ClockE2eHarness.assertText(device, "Seattle")
        ClockE2eHarness.assertNoDesc(device, "Reorder Seattle")

        // Removal persists across relaunch.
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_CLOCK)
        ClockE2eHarness.assertNoText(device, "Anchorage")
        ClockE2eHarness.assertText(device, "Seattle")

        // Remove last city and verify world-clock list empties cleanly.
        ClockE2eHarness.clickClickableByDesc(device, "Add")
        ClockE2eHarness.assertText(device, "Select Cities")
        ClockE2eHarness.clickText(device, "Seattle")
        ClockE2eHarness.clickText(device, "Done")
        ClockE2eHarness.waitUntilGone(device, By.text("Select Cities"))

        ClockE2eHarness.assertNoText(device, "Seattle")
        ClockE2eHarness.awaitUntil("world-clock cities persisted empty") {
            ClockE2eHarness.block { WorldClockCities.get(ds).isEmpty() }
        }
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun timer_createAddTimePauseResumeResetSecondCancelCompletedDelete_fullLifecycle() {
        val device = ClockE2eHarness.launch()
        val repo = ClockE2eHarness.repository()

        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_TIMER)
        ClockE2eHarness.assertText(device, "Timer name (optional)")

        // 1. Create and start a named 2:00 timer.
        ClockE2eHarness.setEditText(device, 0, "Pasta")
        ClockE2eHarness.ensureVisibleAfterEdit(device, "2").click()
        ClockE2eHarness.clickText(device, "00")
        ClockE2eHarness.clickClickableByDesc(device, "Start timer")

        ClockE2eHarness.assertText(device, "Pasta")
        ClockE2eHarness.assertText(device, "Running")

        // 2. Add 1 minute (+ 1:00) and verify total duration grows to 3:00.
        // Wait for the Reset button to settle into the action row after the first tick so the
        // "+ 1:00" button does not shift horizontally mid-tap.
        ClockE2eHarness.assertText(device, "Reset")
        ClockE2eHarness.clickClickableByDesc(device, "Add 1 minute")
        ClockE2eHarness.awaitUntil("timer extended to 3 minutes") {
            ClockE2eHarness.block { repo.getAllTimers().singleOrNull()?.totalLength == 3.minutes }
        }

        // 3. Pause timer, verify Paused state & Reset button, and verify persistence across relaunch.
        ClockE2eHarness.clickClickableByDesc(device, "Pause")
        ClockE2eHarness.assertText(device, "Paused")
        ClockE2eHarness.assertText(device, "Reset")
        assertNotNull("Play button missing while paused", ClockE2eHarness.findClickableByDesc(device, "Play"))

        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_TIMER)
        ClockE2eHarness.assertText(device, "Pasta")
        ClockE2eHarness.assertText(device, "Paused")

        // 4. Resume timer and verify Running state returns.
        ClockE2eHarness.clickClickableByDesc(device, "Play")
        ClockE2eHarness.assertText(device, "Running")

        // 5. Reset timer -> returns to Paused at full 3:00 duration.
        ClockE2eHarness.clickText(device, "Reset")
        ClockE2eHarness.assertText(device, "Paused")
        assertNotNull(
            "expected countdown readout 3:00 remaining, Paused",
            ClockE2eHarness.waitDescContains(device, "3:00 remaining, Paused"),
        )
        ClockE2eHarness.awaitUntil("timer reset to full duration") {
            val t = ClockE2eHarness.block { repo.getAllTimers().singleOrNull() }
            t != null && !t.isRunning && t.remainingLength == 3.minutes
        }

        // 6. Open new-timer keypad via FAB and cancel back to list.
        ClockE2eHarness.clickClickableByDesc(device, "Add")
        ClockE2eHarness.assertText(device, "Timer name (optional)")
        ClockE2eHarness.clickClickableByDesc(device, "Cancel new timer")
        ClockE2eHarness.assertText(device, "Pasta")
        assertEquals(1, ClockE2eHarness.block { repo.getAllTimers().size })

        // 7. Add a second timer ("Tea", 1:00) and verify both exist.
        ClockE2eHarness.clickClickableByDesc(device, "Add")
        ClockE2eHarness.setEditText(device, 0, "Tea")
        ClockE2eHarness.ensureVisibleAfterEdit(device, "1").click()
        ClockE2eHarness.clickText(device, "00")
        ClockE2eHarness.clickClickableByDesc(device, "Start timer")
        ClockE2eHarness.awaitUntil("two timers persisted") {
            ClockE2eHarness.block { repo.getAllTimers().size == 2 }
        }

        // 8. Delete both timers and verify keypad returns on empty list.
        ClockE2eHarness.clickClickableByDesc(device, "Delete")
        ClockE2eHarness.awaitUntil("one timer left after first delete") {
            ClockE2eHarness.block { repo.getAllTimers().size == 1 }
        }
        ClockE2eHarness.clickClickableByDesc(device, "Delete")
        ClockE2eHarness.awaitUntil("all timers deleted") {
            ClockE2eHarness.block { repo.getAllTimers().isEmpty() }
        }
        ClockE2eHarness.assertText(device, "Timer name (optional)")

        // 9. Completed timer state: Completed badge, no +1:00, restart FAB restarts to Running.
        ClockE2eHarness.seedTimer(
            Timer(
                isRunning = false,
                name = "Brew",
                remainingStartTime = ClockE2eHarness.FIXED_INSTANT,
                remainingLength = Duration.ZERO,
                totalLength = 2.minutes,
            ),
        )
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_TIMER)
        ClockE2eHarness.assertText(device, "Brew")
        ClockE2eHarness.assertText(device, "Completed")
        ClockE2eHarness.assertNoText(device, "+ 1:00")
        ClockE2eHarness.assertText(device, "Reset")

        clickCompletedRestartFab(device)
        ClockE2eHarness.assertText(device, "Running")
        ClockE2eHarness.clickClickableByDesc(device, "Delete")
        ClockE2eHarness.assertText(device, "Timer name (optional)")
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun stopwatch_startMultipleLapsPauseResumePersistReset_fullLifecycle() {
        val device = ClockE2eHarness.launch()
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_STOPWATCH)

        // 1. Initial idle state.
        ClockE2eHarness.assertText(device, "0:00")
        ClockE2eHarness.assertText(device, "Laps")
        ClockE2eHarness.assertText(device, "Split")
        ClockE2eHarness.assertText(device, "Total")
        ClockE2eHarness.assertNoText(device, "# 1")
        assertNotNull("Start stopwatch FAB missing", ClockE2eHarness.findClickableByDesc(device, "Start stopwatch"))
        ClockE2eHarness.assertNoDesc(device, "Record lap")
        ClockE2eHarness.assertNoDesc(device, "Reset stopwatch")

        // 2. Start stopwatch and wait for elapsed > 0 so Reset and live counting are proven.
        ClockE2eHarness.clickClickableByDesc(device, "Start stopwatch")
        assertNotNull("Pause stopwatch FAB missing", ClockE2eHarness.findClickableByDesc(device, "Pause stopwatch"))
        assertNotNull("Record lap button missing", ClockE2eHarness.findClickableByDesc(device, "Record lap"))
        assertNotNull("Reset stopwatch button missing", ClockE2eHarness.findClickableByDesc(device, "Reset stopwatch"))
        ClockE2eHarness.awaitUntil("stopwatch dial advances past 0:00 0.00") {
            !device.hasObject(By.desc("Stopwatch 0:00 0.00"))
        }

        // 3. Record two laps and verify actual numbered lap rows (# 1, # 2).
        ClockE2eHarness.clickClickableByDesc(device, "Record lap")
        ClockE2eHarness.assertText(device, "# 1")
        assertNotNull("Lap 1 row semantics missing", ClockE2eHarness.waitDescContains(device, "Lap 1"))

        SystemClock.sleep(300L)
        ClockE2eHarness.clickClickableByDesc(device, "Record lap")
        ClockE2eHarness.assertText(device, "# 2")
        assertNotNull("Lap 2 row semantics missing", ClockE2eHarness.waitDescContains(device, "Lap 2"))

        // 4. Pause stopwatch -> Record lap hides, Start and Reset stay visible, laps survive relaunch.
        ClockE2eHarness.clickClickableByDesc(device, "Pause stopwatch")
        assertNotNull(
            "Start stopwatch FAB missing after pause",
            ClockE2eHarness.findClickableByDesc(device, "Start stopwatch"),
        )
        ClockE2eHarness.assertNoDesc(device, "Record lap")
        assertNotNull(
            "Reset stopwatch missing while paused",
            ClockE2eHarness.findClickableByDesc(device, "Reset stopwatch"),
        )

        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_STOPWATCH)
        ClockE2eHarness.assertText(device, "# 1")
        ClockE2eHarness.assertText(device, "# 2")
        assertNotNull(
            "Start stopwatch missing after relaunch",
            ClockE2eHarness.findClickableByDesc(device, "Start stopwatch"),
        )
        assertNotNull(
            "Reset stopwatch missing after relaunch",
            ClockE2eHarness.findClickableByDesc(device, "Reset stopwatch"),
        )

        // 5. Resume from paused state.
        ClockE2eHarness.clickClickableByDesc(device, "Start stopwatch")
        assertNotNull(
            "Pause stopwatch missing after resume",
            ClockE2eHarness.findClickableByDesc(device, "Pause stopwatch"),
        )
        assertNotNull("Record lap missing after resume", ClockE2eHarness.findClickableByDesc(device, "Record lap"))

        // 6. Reset stopwatch -> clears laps, returns dial to 0:00, and persists reset across relaunch.
        ClockE2eHarness.clickClickableByDesc(device, "Reset stopwatch")
        ClockE2eHarness.assertNoText(device, "# 1")
        ClockE2eHarness.assertNoText(device, "# 2")
        ClockE2eHarness.assertText(device, "0:00")
        ClockE2eHarness.assertNoDesc(device, "Record lap")
        ClockE2eHarness.assertNoDesc(device, "Reset stopwatch")
        assertNotNull(
            "Start stopwatch missing after reset",
            ClockE2eHarness.findClickableByDesc(device, "Start stopwatch"),
        )

        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_STOPWATCH)
        ClockE2eHarness.assertNoText(device, "# 1")
        ClockE2eHarness.assertNoDesc(device, "Reset stopwatch")
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun alarmSettings_allControlsPersistAndApplyToNewAlarms() {
        val device = ClockE2eHarness.launch()

        // 1. Open Alarm settings from the Alarm tab top bar.
        ClockE2eHarness.clickClickableByDesc(device, "Settings")
        ClockE2eHarness.assertText(device, "Alarm settings")
        ClockE2eHarness.assertText(device, "Defaults for new alarms")
        ClockE2eHarness.assertText(device, "Sound")
        ClockE2eHarness.assertText(device, "Vibrate")
        ClockE2eHarness.assertText(device, "Snooze length")
        ClockE2eHarness.assertText(device, "Gradually increase volume")

        // 2. Verify initial defaults, then change Vibrate, Snooze length, and Gradual volume.
        val vibrateToggle = ClockE2eHarness.findToggleByText(device, "Vibrate")
        assertNotNull("Vibrate toggle missing in Alarm settings", vibrateToggle)
        assertTrue("default Vibrate setting should be on", vibrateToggle!!.isChecked)
        ClockE2eHarness.assertText(device, "5 min")
        ClockE2eHarness.assertText(device, "Off")

        vibrateToggle.click()
        ClockE2eHarness.awaitUntil("Vibrate toggled off") {
            ClockE2eHarness.findToggleByText(device, "Vibrate", 1_000L)?.isChecked == false
        }

        ClockE2eHarness.clickText(device, "Snooze length")
        ClockE2eHarness.clickText(device, "15 min")
        ClockE2eHarness.assertText(device, "15 min")

        ClockE2eHarness.clickText(device, "Gradually increase volume")
        ClockE2eHarness.clickText(device, "30s")
        ClockE2eHarness.assertText(device, "30s")

        // 3. Navigate back, relaunch, reopen settings and confirm every change persisted.
        ClockE2eHarness.clickClickableByDesc(device, "Back")
        ClockE2eHarness.assertText(device, "Set an alarm")

        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.clickClickableByDesc(device, "Settings")
        ClockE2eHarness.assertText(device, "Alarm settings")
        assertFalse(
            "Vibrate off must persist after relaunch",
            ClockE2eHarness.findToggleByText(device, "Vibrate")!!.isChecked,
        )
        ClockE2eHarness.assertText(device, "15 min")
        ClockE2eHarness.assertText(device, "30s")

        // 4. Create a new alarm and verify it inherits the updated defaults.
        ClockE2eHarness.clickClickableByDesc(device, "Back")
        ClockE2eHarness.createAlarmViaUi(device, "Inherited Defaults")
        ClockE2eHarness.clickClickableByDesc(device, "Expand alarm options")
        assertFalse(
            "new alarm must inherit Vibrate=false",
            ClockE2eHarness.findToggleByText(device, "Vibrate")!!.isChecked,
        )
        assertNotNull("new alarm must inherit 15 min snooze", ClockE2eHarness.waitDesc(device, "Snooze length: 15 min"))
        assertNotNull(
            "new alarm must inherit 30s gradual volume",
            ClockE2eHarness.waitDesc(device, "Gradually increase volume: 30s"),
        )
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    /**
     * Taps the top-left time display region of the first AlarmCard so it opens
     * `AlarmSetTimeDialog` without hitting the trailing Switch/Delete/Expand buttons or the
     * weekday row below.
     */
    private fun openAlarmTimePicker(device: androidx.test.uiautomator.UiDevice) {
        val card = ClockE2eHarness.waitDesc(device, "Edit alarm time")
        assertNotNull("AlarmCard with 'Edit alarm time' missing", card)
        val bounds = card!!.visibleBounds
        val x = bounds.left + bounds.width() / 5
        val y = bounds.top + (bounds.height() / 5).coerceAtMost(80)
        device.click(x, y)
        device.waitForIdle()
    }

    /**
     * On a Completed TimerCard, both the "Reset" FilledTonalButton and the restart FAB carry
     * `IconRestartAlt` ("Restart"). Pick the rightmost clickable Restart control (the FAB, which
     * does not carry the "Reset" text label) so tapping it restarts the timer into Running state.
     */
    private fun clickCompletedRestartFab(device: androidx.test.uiautomator.UiDevice) {
        var fab: androidx.test.uiautomator.UiObject2? = null
        ClockE2eHarness.awaitUntil("completed timer restart FAB present") {
            val candidates =
                (
                    device.findObjects(By.clickable(true).desc("Restart")) +
                        device.findObjects(By.clickable(true).hasDescendant(By.desc("Restart")))
                ).filterNot { obj -> obj.text == "Reset" || obj.hasObject(By.text("Reset")) }
            fab = candidates.maxByOrNull { it.visibleBounds.right }
            fab != null
        }
        fab!!.click()
        device.waitForIdle()
    }
}
