package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Home & Cart browse E2E tests covering all Home states (no address, no
 * restaurants, seeded open/closed merchant cards) and empty Cart state.
 */
@RunWith(AndroidJUnit4::class)
class FoodHomeTest {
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
    fun launch_emptyAddressAndEmptyCart_renderExpectedEmptyStates() {
        val device = harness.launchApp()

        // Home without a saved address prompts the user to add one.
        harness.waitText("Set your address")
        harness.waitText("Add an address in Account")

        // Cart tab renders its empty state.
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("Your cart is empty")
        harness.waitText("Add items from a restaurant")

        // Returning to Home preserves the no-address state.
        harness.clickTab(FoodDeliveryE2eHarness.HOME_TAB)
        harness.waitText("Set your address")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun home_withAddressAndNoMerchants_showsNoRestaurantsFound() {
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)
        harness.backend.merchants = emptyList()

        val device = harness.launchApp()
        harness.waitText("No restaurants found")
        harness.waitText("Check your connection")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun home_seededMerchants_rendersMetadataAndOpensRestaurant() {
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)

        val device = harness.launchApp()
        // Open merchant metadata: name, tags, rating, distance, DoorDash savings, rewards, open window.
        harness.waitText("Burger Barn")
        harness.waitText("American · Burgers")
        harness.waitDesc("Rated 4.5 stars")
        harness.waitText("0.4 mi")
        harness.waitText("Save $4 vs DoorDash")
        harness.waitText("5% back")
        harness.waitText("Open until 10:00 PM")

        // Closed merchant renders its closing time.
        harness.scrollToText("Pasta Palace")
        harness.waitText("Closed · opens 11:00 AM")

        // Tapping a merchant card opens its menu detail screen.
        harness.scrollToTop()
        harness.clickText("Burger Barn")
        harness.waitText("Mains")
        harness.waitText("Burger")
        harness.waitText("$12.50 on DD")
        harness.waitText("Customizable")
        assertEquals(harness.packageName, device.currentPackageName)
    }
}
