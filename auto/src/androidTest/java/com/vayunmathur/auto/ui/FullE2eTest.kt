package com.vayunmathur.auto.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: starts from a clean state, grants every headlessly grantable
 * permission, and asserts the app settles past `Route.Loading` onto the
 * phone-side disconnected connection status screen.
 *
 * Unlike the car display (driven through the Desktop Head Unit loop), the
 * phone side of Auto is an ordinary launcher app: `MainActivity` carries a
 * MAIN/LAUNCHER filter, so the platform launcher intent resolves it. Opening
 * it starts `ProjectionService`, and with no head unit attached the first
 * screen is the disconnected status card asserted below.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun launch_grantsPermissions_showsConnectionStatus() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.waitText(device, "Auto")
        AutoE2eHarness.assertRowContains(device, "Connection", "Not connected to a car", maxSwipes = 2)
        AutoE2eHarness.waitText(device, "Pairing")
        AutoE2eHarness.waitText(device, "Car dock")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
