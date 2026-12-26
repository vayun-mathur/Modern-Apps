package com.vayunmathur.auto.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e: drives the app's primary phone-side user flow with real
 * navigation and loaded-content assertions beyond the launch-only [FullE2eTest]:
 * status -> Pairing instructions -> back -> Car dock (loaded) -> up -> status.
 *
 * UiDevice polling, not compose-test (see [FullE2eTest] for why).
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun connectionToPairingAndDock_coreJourney() {
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openPairing(device)
        AutoE2eHarness.waitText(device, "USB cable")
        AutoE2eHarness.waitText(device, "Wireless")
        device.pressBack()
        AutoE2eHarness.waitText(device, "Connection")
        AutoE2eHarness.openCarDock(device)
        AutoE2eHarness.waitText(device, "Phone")
        AutoE2eHarness.navigateUp(device)
        AutoE2eHarness.waitText(device, "Connection")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
