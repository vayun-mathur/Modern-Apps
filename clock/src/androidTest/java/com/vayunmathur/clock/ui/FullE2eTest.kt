package com.vayunmathur.clock.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full launch & tab-navigation E2E test: grants every requested permission, verifies the
 * permission gate clears into the default Alarm tab, exercises all four sibling tabs plus the
 * Clock <-> Alarm horizontal swipe group, and confirms the app stays alive in foreground.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        ClockE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        ClockE2eHarness.resetAppState()
    }

    @Test
    fun launch_grantsPermissions_showsAlarms() {
        val device = ClockE2eHarness.launch()

        // Default start tab is Alarm with all four bottom tabs visible.
        ClockE2eHarness.assertText(device, ClockE2eHarness.TAB_CLOCK)
        ClockE2eHarness.assertText(device, ClockE2eHarness.TAB_ALARM)
        ClockE2eHarness.assertText(device, ClockE2eHarness.TAB_TIMER)
        ClockE2eHarness.assertText(device, ClockE2eHarness.TAB_STOPWATCH)
        ClockE2eHarness.assertText(device, "Set an alarm")

        // Navigate across every tab and assert each screen renders its live controls.
        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_CLOCK)
        assertNotNull(
            "Clock tab Add city FAB missing",
            ClockE2eHarness.findClickableByDesc(device, "Add"),
        )

        // Swipe left from Clock -> Alarm (CLOCK_SWIPE_PAGES order: Clock, Alarm).
        ClockE2eHarness.swipeLeftOnContent(device)
        ClockE2eHarness.assertText(device, "Set an alarm")

        // Swipe right from Alarm -> Clock.
        ClockE2eHarness.swipeRightOnContent(device)
        assertNotNull(
            "Swiping right from Alarm did not return to Clock",
            ClockE2eHarness.findClickableByDesc(device, "Add"),
        )

        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_TIMER)
        ClockE2eHarness.assertText(device, "Timer name (optional)")

        ClockE2eHarness.selectTab(device, ClockE2eHarness.TAB_STOPWATCH)
        assertNotNull(
            "Stopwatch start FAB missing",
            ClockE2eHarness.findClickableByDesc(device, "Start stopwatch"),
        )

        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }
}
