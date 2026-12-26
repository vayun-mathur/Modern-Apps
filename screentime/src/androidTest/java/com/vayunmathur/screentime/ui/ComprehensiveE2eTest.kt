package com.vayunmathur.screentime.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect-based E2E: verifies Week <-> Day period toggling updates the header average
 * and date label, and verifies tapping a deterministically seeded app row opens
 * `AppDetailsScreen` with its real label, timer, and pause controls.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Before
    fun setUp() {
        ScreenTimeE2eHarness.resetState()
        ScreenTimeE2eHarness.grantAllPermissions(grantUsageAccess = true)
    }

    @After
    fun tearDown() {
        ScreenTimeE2eHarness.resetState()
        ScreenTimeE2eHarness.setUsageAccess(true)
    }

    @Test
    fun appDetailsOpen_periodToggleChangesTotal() {
        val device = ScreenTimeE2eHarness.device()
        val context = ScreenTimeE2eHarness.targetContext()
        val packageName = context.packageName
        val (fixturePkg, fixtureLabel) = ScreenTimeE2eHarness.resolveDeterministicApp(context)

        // Seed a deterministic timer so the app row always renders on a clean emulator
        // (ScreenTimeViewModel keeps timed apps even at 0 ms usage).
        ScreenTimeE2eHarness.seedTimer(context, fixturePkg, 45)
        ScreenTimeE2eHarness.launchMain(device, context)

        // Verify default Week view -> switch to Day view -> switch back to Week view.
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_DAY)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_HOURLY_AVERAGE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.RANGE_TODAY)

        ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_WEEK)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)

        // Open the seeded app row directly (no blind clicking over bottom-bar tabs).
        val appRow = ScreenTimeE2eHarness.scrollToText(device, fixtureLabel)
        ScreenTimeE2eHarness.clickCenter(device, appRow)

        ScreenTimeE2eHarness.waitText(device, fixtureLabel)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_USAGE)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.DETAILS_TIMER)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.TIMER_45_MIN)
        ScreenTimeE2eHarness.scrollToText(device, ScreenTimeE2eHarness.DETAILS_PAUSE_APP)
        assertEquals(packageName, device.currentPackageName)
    }
}
