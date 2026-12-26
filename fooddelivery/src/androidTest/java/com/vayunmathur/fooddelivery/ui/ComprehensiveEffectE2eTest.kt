package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect E2E for `:fooddelivery`.
 *
 * Exercises the end-to-end browse -> restaurant -> add -> cart -> checkout
 * flow (never placing a real order or touching Stripe) plus empty-store states,
 * 100% offline via [FoodDeliveryE2eHarness].
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    private val harness = FoodDeliveryE2eHarness()

    @Before
    fun setUp() {
        harness.setUp()
    }

    @After
    fun tearDown() {
        harness.tearDown()
    }

    @Test
    fun seededFlow_browseAddCartCheckout_andAddressValidation() {
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)
        val device = harness.launchApp()

        // Address-form validation: Account -> Add address -> empty Save
        // surfaces Required markers and keeps the form open.
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)
        harness.clickDesc("Add address")
        harness.waitText("Add Address")
        harness.clickText("Save")
        harness.scrollToText("Required")
        harness.scrollToTop()
        assertNotNull(
            "address form closed after an empty submit",
            device.findObject(By.text("Add Address")),
        )
        harness.clickText("Cancel")
        harness.waitGone("Add Address")

        // Seeded browse: Home lists Burger Barn, tapping opens menu.
        harness.clickTab(FoodDeliveryE2eHarness.HOME_TAB)
        harness.clickText("Burger Barn")
        harness.waitText("Classic Melt")

        // Simple item add via its explicit IconButton content description.
        harness.clickDesc("Add Classic Melt to cart")
        harness.clickDesc("Back")

        // Cart effect: line item, subtotal ($8.99), 9% tax ($0.81), total ($9.80).
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("1x Classic Melt")
        harness.waitText("$8.99")
        harness.waitText("$0.81")
        harness.waitText("$9.80")

        // Checkout effect: summary, server-priced breakdown, and Place Order surface
        // (never clicked; fake checkout omits clientSecret so Stripe is never called).
        harness.clickClickableText("Checkout")
        harness.waitText("Checkout")
        harness.waitText("Order Summary")
        harness.waitText("1x Classic Melt")
        harness.scrollToText("Delivery fee")
        harness.waitText("$2.99")
        harness.waitTextContains("Place Order")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun clearedStores_showHomeAndCartEmptyStates() {
        val device = harness.launchApp()
        harness.waitText("Set your address")
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("Your cart is empty")
        assertEquals(harness.packageName, device.currentPackageName)
    }
}
