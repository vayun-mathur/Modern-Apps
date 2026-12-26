package com.vayunmathur.shop.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey e2e: clean first-run profile gate -> fill required fields -> Continue ->
 * lands on Search tab with initial prompt and full 4-tab navigation chrome.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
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
    fun completeProfileReachesSearch_coreJourney() {
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.completeProfileSetup(
            device = device,
            firstName = "Journey",
            lastName = "Tester",
            email = "journey@example.com",
            phone = "+15551234567",
        )
        // Initial SearchScreen state after Route.Loading / ProfileSetup resolves.
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_MESSAGE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.TAB_SEARCH)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.TAB_CART)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.TAB_ORDERS)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.TAB_PROFILE)
        ShopE2eHarness.assertForeground(device)
    }
}
