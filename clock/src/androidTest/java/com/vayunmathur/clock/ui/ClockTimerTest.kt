package com.vayunmathur.clock.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: open the Timer tab, verify keypad digit entry and backspace, start a named timer,
 * and assert the running timer card is visible and persists across relaunch.
 */
@RunWith(AndroidJUnit4::class)
class ClockTimerTest {
    @Before
    fun setUp() {
        ClockE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        ClockE2eHarness.resetAppState()
    }

    @Test
    fun timerStart_showsRunningTimer() {
        val device = ClockE2eHarness.launch()
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_TIMER)

        // Empty state shows the keypad with start disabled at 00:00:00.
        ClockE2eHarness.assertText(device, "Timer name (optional)")
        val initialStart = ClockE2eHarness.findClickableByDesc(device, "Start timer")
        assertNotNull("timer start control never appeared", initialStart)
        assertFalse(
            "start timer should be disabled at zero duration",
            ClockE2eHarness.isControlEnabled(initialStart),
        )

        // Exercise digit entry + backspace on the keypad.
        ClockE2eHarness.clickText(device, "1")
        ClockE2eHarness.clickText(device, "2")
        ClockE2eHarness.clickText(device, "3")
        ClockE2eHarness.clickClickableByDesc(device, "Backspace")
        assertNotNull(
            "keypad readout did not reflect backspace",
            ClockE2eHarness.waitDescContains(device, "00 hours, 00 minutes, 12 seconds"),
        )
        ClockE2eHarness.clickClickableByDesc(device, "Backspace")
        ClockE2eHarness.clickClickableByDesc(device, "Backspace")

        // Enter 1:00 (1, 00) and name the timer so it stays running throughout verification.
        ClockE2eHarness.setEditText(device, 0, "Boil Eggs")
        val one = ClockE2eHarness.ensureVisibleAfterEdit(device, "1")
        one.click()
        ClockE2eHarness.clickText(device, "00")

        ClockE2eHarness.clickClickableByDesc(device, "Start timer")

        ClockE2eHarness.assertText(device, "Boil Eggs")
        ClockE2eHarness.assertText(device, "Running")

        // Running timer persists across relaunch.
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_TIMER)
        ClockE2eHarness.assertText(device, "Boil Eggs")
        ClockE2eHarness.assertText(device, "Running")
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }
}
