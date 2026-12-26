package com.vayunmathur.shop.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for shop:
 * - Deterministic offline search renders the seeded product row (title, price, store).
 * - Incomplete first-run profile surfaces validation error (after scrolling to the form footer)
 *   and keeps the ProfileSetup gate locked.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Before
    fun setUp() {
        ShopE2eHarness.installBackend()
    }

    @After
    fun tearDown() {
        ShopE2eHarness.restoreBackend()
    }

    @Test
    fun seededSearch_search_rendersSeededProductRow() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.submitSearch(device, ShopE2eFixtures.SEARCH_TERM)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRICE_FROM)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_TRAIL)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun profileForm_incomplete_showsValidationError() {
        ShopE2eHarness.resetState(profile = null)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        ShopE2eHarness.fillProfileField(device, 0, ShopE2eFixtures.FIELD_FIRST_NAME, "Effect")
        // Validation error and Continue button live in the last LazyColumn item below Delivery address.
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.VALIDATION_MISSING)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_CONTINUE)
        assertNull(
            "Cart tab must not appear while profile is incomplete",
            device.findObject(By.text(ShopE2eFixtures.TAB_CART)),
        )
        ShopE2eHarness.scrollUpToText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        ShopE2eHarness.assertForeground(device)
    }
}
