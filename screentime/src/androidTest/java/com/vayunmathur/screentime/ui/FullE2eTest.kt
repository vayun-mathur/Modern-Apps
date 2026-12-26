package com.vayunmathur.screentime.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E launch test: starts from deterministic clean state, grants requested
 * permissions plus the `GET_USAGE_STATS` and `SCHEDULE_EXACT_ALARM` appops, and
 * asserts the host lands on the granted weekly usage dashboard.
 *
 * Screen Time exposes `.LauncherAlias` on ordinary installs and hides it on MAOS
 * where Settings drives the app; launching `MainActivity` explicitly works
 * identically on both ordinary emulators and MAOS images.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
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
    fun launch_grantsPermissions_showsUsageDashboard() {
        val device = ScreenTimeE2eHarness.device()
        val packageName = ScreenTimeE2eHarness.packageName()

        ScreenTimeE2eHarness.launchMain(device)

        // Granted usage access clears the in-dashboard no-access prompt and renders
        // the default Week totals card.
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_TOTAL)
        ScreenTimeE2eHarness.waitText(device, ScreenTimeE2eHarness.STAT_DAILY_AVERAGE)
        ScreenTimeE2eHarness.assertNoText(device, ScreenTimeE2eHarness.NO_ACCESS_TITLE)
        assertEquals(packageName, device.currentPackageName)
    }
}
