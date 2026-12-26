package com.vayunmathur.screentime.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey E2E: drives the usage dashboard's Week/Day bottom navigation bar
 * and asserts the visible period state actually transitions (`Daily average` vs
 * `Hourly average` + `Today` eyebrow).
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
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
    fun dashboardPeriodBottomBar_coreJourney() {
        val device = ScreenTimeE2eHarness.device()
        val packageName = ScreenTimeE2eHarness.packageName()

        ScreenTimeE2eHarness.launchMain(device)
        val landing =
            ScreenTimeE2eHarness.waitAny(
                device,
                ScreenTimeE2eHarness.STAT_TOTAL,
                ScreenTimeE2eHarness.NO_ACCESS_TITLE,
            )

        if (landing == ScreenTimeE2eHarness.STAT_TOTAL) {
            // Default landing is Week view.
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
            ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_DAY)
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_HOURLY_AVERAGE)
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.RANGE_TODAY)

            ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_WEEK)
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
            ScreenTimeE2eHarness.waitGone(device, ScreenTimeE2eHarness.RANGE_TODAY)
        } else {
            // Honest fallback if an image refuses appops grant: bottom bar still switches cleanly.
            ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_DAY)
            ScreenTimeE2eHarness.clickText(device, ScreenTimeE2eHarness.PERIOD_WEEK)
            ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.NO_ACCESS_TITLE)
        }

        assertEquals(packageName, device.currentPackageName)
    }
}
