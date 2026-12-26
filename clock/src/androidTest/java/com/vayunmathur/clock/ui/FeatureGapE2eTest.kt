package com.vayunmathur.clock.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E regressions: stopwatch numbered lap rows & reset clearing, world-clock city
 * search/add persistence, alarm-settings Choice dropdown persistence, and timer pause/resume/
 * reset/delete transitions.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        ClockE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        ClockE2eHarness.resetAppState()
    }

    @Test
    fun stopwatch_lapsAppearInList_pauseResetClears() {
        val device = ClockE2eHarness.launch()
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_STOPWATCH)

        ClockE2eHarness.clickClickableByDesc(device, "Start stopwatch")
        ClockE2eHarness.awaitUntil("stopwatch dial advances past 0:00 0.00") {
            !device.hasObject(By.desc("Stopwatch 0:00 0.00"))
        }

        ClockE2eHarness.clickClickableByDesc(device, "Record lap")
        ClockE2eHarness.assertText(device, "# 1")
        SystemClock.sleep(300L)
        ClockE2eHarness.clickClickableByDesc(device, "Record lap")
        ClockE2eHarness.assertText(device, "# 2")

        ClockE2eHarness.clickClickableByDesc(device, "Pause stopwatch")
        assertNotNull(
            "Start stopwatch missing after pause",
            ClockE2eHarness.findClickableByDesc(device, "Start stopwatch"),
        )

        ClockE2eHarness.clickClickableByDesc(device, "Reset stopwatch")
        ClockE2eHarness.assertNoText(device, "# 1")
        ClockE2eHarness.assertNoText(device, "# 2")
        assertNotNull(
            "after reset the stopwatch offers Start stopwatch again",
            ClockE2eHarness.findClickableByDesc(device, "Start stopwatch"),
        )
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun worldClock_searchAddGeneva_appearsInList() {
        val device = ClockE2eHarness.launch()
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_CLOCK)

        ClockE2eHarness.clickClickableByDesc(device, "Add")
        ClockE2eHarness.assertText(device, "Select Cities")

        // Geneva is the unique exact match for "Geneva" in assets/cities.bin (Europe/Zurich).
        ClockE2eHarness.setEditText(device, 0, "Geneva")
        ClockE2eHarness.assertText(device, "Europe/Zurich")
        val genevaRow = ClockE2eHarness.findToggleByText(device, "Geneva")
        assertNotNull("Geneva city row missing", genevaRow)
        genevaRow!!.click()
        ClockE2eHarness.awaitUntil("Geneva selected") {
            ClockE2eHarness.findToggleByText(device, "Geneva", 1_000L)?.isChecked == true
        }
        ClockE2eHarness.ensureVisibleAfterEdit(device, "Done").click()
        ClockE2eHarness.waitUntilGone(device, By.text("Select Cities"))

        ClockE2eHarness.assertText(device, "Geneva")

        // Persists across relaunch.
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_CLOCK)
        ClockE2eHarness.assertText(device, "Geneva")
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun alarmSettings_snoozeLength_persists() {
        val device = ClockE2eHarness.launch()

        ClockE2eHarness.clickClickableByDesc(device, "Settings")
        ClockE2eHarness.assertText(device, "Alarm settings")
        ClockE2eHarness.assertText(device, "Defaults for new alarms")
        ClockE2eHarness.assertText(device, "Snooze length")
        ClockE2eHarness.assertText(device, "5 min")

        // SettingsPage Choice renders a SettingsSelectRow dropdown (not a SeekBar).
        ClockE2eHarness.clickText(device, "Snooze length")
        ClockE2eHarness.clickText(device, "10 min")
        ClockE2eHarness.assertText(device, "10 min")

        ClockE2eHarness.clickClickableByDesc(device, "Back")
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.clickClickableByDesc(device, "Settings")
        ClockE2eHarness.assertText(device, "Snooze length")
        ClockE2eHarness.assertText(device, "10 min")
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun timer_pauseResume_thenResetAndDelete_returnsToKeypad() {
        val device = ClockE2eHarness.launch()
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_TIMER)

        ClockE2eHarness.assertText(device, "Timer name (optional)")
        ClockE2eHarness.clickText(device, "1")
        ClockE2eHarness.clickText(device, "00")
        ClockE2eHarness.clickClickableByDesc(device, "Start timer")
        ClockE2eHarness.assertText(device, "Running")

        // Pause -> Paused badge + Play FAB.
        ClockE2eHarness.clickClickableByDesc(device, "Pause")
        ClockE2eHarness.assertText(device, "Paused")

        // Resume -> Running badge.
        ClockE2eHarness.clickClickableByDesc(device, "Play")
        ClockE2eHarness.assertText(device, "Running")

        // Reset -> keeps card in Paused state at full 1:00 duration.
        ClockE2eHarness.clickText(device, "Reset")
        ClockE2eHarness.assertText(device, "Paused")
        assertNotNull(
            "expected countdown readout 1:00 remaining, Paused",
            ClockE2eHarness.waitDescContains(device, "1:00 remaining, Paused"),
        )

        // Delete -> removes last timer and returns to keypad.
        ClockE2eHarness.clickClickableByDesc(device, "Delete")
        ClockE2eHarness.assertText(device, "Timer name (optional)")
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }
}
