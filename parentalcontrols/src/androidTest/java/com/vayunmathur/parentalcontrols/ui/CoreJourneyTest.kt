package com.vayunmathur.parentalcontrols.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.parentalcontrols.data.ParentPin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e: drives the app's primary user flow with real navigation and persistence
 * assertions beyond the launch-only [FullE2eTest].
 *
 * Core flow: cold dashboard -> Manage your PIN -> first-run PIN creation (enter + repeat) ->
 * Save -> returns to controls dashboard with the verifier persisted.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {

    @Before
    fun setUp() {
        ParentalControlsE2eHarness.grantAllRequestedPermissions()
        ParentalControlsE2eHarness.resetAppState()
    }

    @Test
    fun createPinReachesDashboard_coreJourney() {
        val device = ParentalControlsE2eHarness.device()
        val context = ParentalControlsE2eHarness.targetContext()
        val packageName = context.packageName

        ParentalControlsE2eHarness.launchMain(device, context)
        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)

        ParentalControlsE2eHarness.clickText(device, ParentalControlsE2eHarness.MANAGE_PIN_ROW)
        ParentalControlsE2eHarness.createPinFromSetupScreen(device, ParentalControlsE2eHarness.TEST_PIN)

        ParentalControlsE2eHarness.waitText(device, ParentalControlsE2eHarness.CONTROLS_FOR_PHONE)
        ParentalControlsE2eHarness.waitAnyText(
            device,
            ParentalControlsE2eHarness.DAILY_LIMIT_ROW,
            ParentalControlsE2eHarness.APP_LIMITS_ROW,
            ParentalControlsE2eHarness.WEB_FILTERS_ROW,
        )

        val pin = ParentPin.get(context)
        assertTrue("PIN should be persisted after setup", pin.isSet())
        assertTrue("saved PIN should verify", pin.verify(ParentalControlsE2eHarness.TEST_PIN))
        assertEquals(packageName, device.currentPackageName)
    }
}
