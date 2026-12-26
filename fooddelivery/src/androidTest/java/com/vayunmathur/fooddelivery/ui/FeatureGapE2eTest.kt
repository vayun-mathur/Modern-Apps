package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature E2E tests for Deals, Orders (empty, signed-out, active delivery,
 * active pickup, delivered), address-form validation, and modifier pricing.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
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
    fun dealsTab_emptyAndSeededStates_renderProgressAndOpenRestaurant() {
        // Empty deals state when no active deals exist.
        harness.backend.deals = listOf(FoodDeliveryE2eFixtures.inactiveDeal)
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.DEALS_TAB)
        harness.waitText("No deals right now")
        harness.waitText("New offers will show up here")

        // Seeded active deals: dollar off + progress bar, percent off + unlocked, inactive filtered out.
        harness.backend.deals =
            listOf(
                FoodDeliveryE2eFixtures.dollarDeal,
                FoodDeliveryE2eFixtures.percentDeal,
                FoodDeliveryE2eFixtures.inactiveDeal,
            )
        harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.DEALS_TAB)
        harness.waitText("Seeded Five Dollar Deal")
        harness.waitText("$5.00 off")
        harness.waitText("2 of 5 orders")
        harness.scrollToText("Twenty Percent Pasta Offer")
        harness.waitText("20% off")
        harness.waitText("Deal unlocked")
        assertNull(
            "inactive deal must not appear",
            device.findObject(By.text("Expired Secret Deal")),
        )

        // Tapping a deal opens its merchant's restaurant screen.
        harness.scrollToTop()
        harness.clickText("Seeded Five Dollar Deal")
        harness.waitText("Burger Barn")
        harness.waitText("Mains")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun ordersTab_signedOutAndEmptyStates_renderExpectedPrompts() {
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ORDERS_TAB)
        harness.waitText("Sign in to view orders")
        harness.waitText("Go to Account to sign in")

        // Signed in with no past orders shows empty history state.
        harness.seedSignedIn()
        harness.backend.orders.clear()
        harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ORDERS_TAB)
        harness.waitText("No orders yet")
        harness.waitText("Past orders appear here")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun ordersList_seededDeliveredActiveDeliveryAndPickup_actionsWork() {
        harness.seedSignedIn()
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ORDERS_TAB)

        // Delivered order renders status, modifier, total, and Rate order button.
        harness.waitText("Burger Barn")
        harness.waitText("Delivered")
        harness.waitText("1x Burger")
        harness.waitText("Extra Cheese")
        harness.waitText("$10.89")
        harness.waitText("Rate order")

        // Active delivery order renders Track order and opens OrderTrackingScreen.
        harness.scrollToText("Track order")
        harness.waitText("Driving to you")
        harness.clickClickableText("Track order")
        harness.waitText("Alex Courier")
        harness.clickDesc("Back")

        // Active pickup order renders Ready for Pickup + Mark picked up -> transitions to Picked Up.
        harness.scrollToText("Mark picked up")
        harness.waitText("Ready for Pickup")
        harness.clickClickableText("Mark picked up")
        harness.scrollToText("Picked Up")
        assertTrue(
            "pickup endpoint should be invoked for order-uuid-9",
            harness.backend.pickedUpOrderUuids.contains("order-uuid-9"),
        )
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun accountAddresses_addForm_emptySaveShowsRequired() {
        val device = harness.launchApp()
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
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun modifierPicker_requiredAndOptionalSelection_updatesCartTotal() {
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)
        val device = harness.launchApp()
        harness.clickText("Burger Barn")
        harness.waitText("Burger")

        // MenuItemRow is clickable via its Customize IconButton (not the text row).
        harness.clickDesc("Customize Burger")
        harness.waitText("Spice Level")
        harness.waitText("Required")
        harness.waitText("Add $9.99")

        // Pick required Spicy (+$0.50) and optional Extra Cheese (+$1.00).
        harness.clickText("Spicy")
        harness.waitText("Add $10.49")
        harness.clickText("Extra Cheese")
        harness.waitText("Add $11.49")
        harness.clickClickableText("Add $11.49")

        // Verify Cart line, modifier summary, subtotal ($11.49), and total ($12.52).
        harness.clickDesc("Back")
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("1x Burger")
        harness.waitText("Spicy, Extra Cheese")
        harness.waitText("$11.49")
        harness.waitText("$12.52")
        assertEquals(harness.packageName, device.currentPackageName)
    }
}
