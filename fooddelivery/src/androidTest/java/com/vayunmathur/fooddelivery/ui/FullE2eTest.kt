package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.fooddelivery.data.CartItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startup, tab switching, and detail back-stack E2E tests.
 *
 * Verifies the app clears `Route.Loading` past the permission gate onto the five
 * bottom-nav tabs (`Home`, `Cart`, `Deals`, `Orders`, `Account`), switches cleanly
 * across every tab, and pops pushed detail routes (`Restaurant`, `Checkout`,
 * `OrderTracking`) via both top-bar Back and system Back.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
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
    fun launch_grantsPermissions_showsAllFiveTabsAndNavigatesAcrossTabs() {
        val device = harness.launchApp()

        // All five bottom-nav tabs paint without sign-in.
        harness.waitText(FoodDeliveryE2eHarness.HOME_TAB)
        harness.waitText(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText(FoodDeliveryE2eHarness.DEALS_TAB)
        harness.waitText(FoodDeliveryE2eHarness.ORDERS_TAB)
        harness.waitText(FoodDeliveryE2eHarness.ACCOUNT_TAB)

        // Home empty-address state settles cleanly after Route.Loading.
        harness.waitText("Set your address")

        // Cart tab -> empty state.
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("Your cart is empty")

        // Deals tab -> seeded active deal renders.
        harness.clickTab(FoodDeliveryE2eHarness.DEALS_TAB)
        harness.waitText(FoodDeliveryE2eFixtures.dollarDeal.title)

        // Orders tab -> signed-out prompt.
        harness.clickTab(FoodDeliveryE2eHarness.ORDERS_TAB)
        harness.waitText("Sign in to view orders")

        // Account tab -> signed-out auth card.
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)
        harness.waitText("Sign in to Food Delivery")

        // Return to Home tab.
        harness.clickTab(FoodDeliveryE2eHarness.HOME_TAB)
        harness.waitText("Set your address")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun detailRoutes_backNavigationReturnsToParentTab() {
        harness.seedSignedIn()
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)
        harness.seedCart(
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.simpleFries,
                quantity = 1,
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "nav-line-1",
            ),
        )
        val device = harness.launchApp()

        // Home -> Restaurant -> top-bar Back -> Home.
        harness.clickText("Burger Barn")
        harness.waitText("Mains")
        harness.clickDesc("Back")
        harness.waitText("Burger Barn")
        harness.waitText(FoodDeliveryE2eHarness.CART_TAB)

        // Cart -> Checkout -> top-bar Back -> Cart.
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("1x Fries")
        harness.clickClickableText("Checkout")
        harness.waitText("Order Summary")
        harness.clickDesc("Back")
        harness.waitText("1x Fries")

        // Orders -> OrderTracking -> system Back -> Orders.
        harness.clickTab(FoodDeliveryE2eHarness.ORDERS_TAB)
        harness.clickClickableText("Track order")
        harness.waitText("Driving to you")
        device.pressBack()
        Thread.sleep(FoodDeliveryE2eHarness.SETTLE_MS)
        harness.waitText("Track order")
        assertEquals(harness.packageName, device.currentPackageName)
    }
}
