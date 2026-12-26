package com.vayunmathur.shop.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the app from clean state, grants every requested permission,
 * and asserts it clears any permission gate and lands on the first-run [Route.ProfileSetup] gate.
 *
 * UiDevice polling, not compose-test (see [ShopE2eHarness]).
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        ShopE2eHarness.installBackend()
        ShopE2eHarness.resetState(profile = null)
    }

    @After
    fun tearDown() {
        ShopE2eHarness.restoreBackend()
    }

    @Test
    fun launch_grantsPermissions_showsProfileSetupForm() {
        val device = ShopE2eHarness.launch(verifyGateWindow = true)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        // While gated on ProfileSetup, bottom navigation tabs must not render.
        assertNull(
            "Cart tab should be hidden behind ProfileSetup gate",
            device.findObject(By.text(ShopE2eFixtures.TAB_CART)),
        )
        assertNull(
            "Orders tab should be hidden behind ProfileSetup gate",
            device.findObject(By.text(ShopE2eFixtures.TAB_ORDERS)),
        )
        ShopE2eHarness.assertForeground(device)
    }
}
