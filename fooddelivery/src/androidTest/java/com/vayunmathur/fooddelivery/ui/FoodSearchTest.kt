package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Restaurant menu search and empty/missing-restaurant E2E tests via
 * `fooddelivery://restaurant/<id>` deep links against deterministic offline data.
 */
@RunWith(AndroidJUnit4::class)
class FoodSearchTest {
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
    fun deepLinkRestaurant_searchByNameDescriptionClearAndNoMatches() {
        val device = harness.launchDeepLink("fooddelivery://restaurant/1")

        // Full menu renders both categories; unavailable item is hidden.
        harness.waitText("Burger Barn")
        harness.waitText("Mains")
        harness.waitText("Burger")
        harness.scrollToText("Fries")
        assertNull(
            "unavailable item must not be rendered",
            device.findObject(By.text("Sold Out Shake")),
        )
        harness.scrollToTop()

        // Filter by item name -> matching item stays, non-matching item disappears.
        val searchField = harness.findTopSearchField()
        searchField.text = "Fries"
        Thread.sleep(DEBOUNCE_SETTLE_MS)
        harness.waitText("Fries")
        harness.waitGone("Burger")

        // Clear via scaffold search Close icon -> full menu returns.
        harness.clickDesc("Close")
        Thread.sleep(DEBOUNCE_SETTLE_MS)
        harness.waitText("Burger")
        harness.waitText("Classic Melt")

        // Filter by description keyword ("brioche" matches Classic Melt only).
        harness.findTopSearchField().text = "brioche"
        Thread.sleep(DEBOUNCE_SETTLE_MS)
        harness.waitText("Classic Melt")
        harness.waitGone("Burger")

        // Clear and enter non-matching gibberish -> empty match state renders.
        harness.clickDesc("Close")
        Thread.sleep(DEBOUNCE_SETTLE_MS)
        harness.findTopSearchField().text = "zzz-no-such-dish-zzz"
        Thread.sleep(DEBOUNCE_SETTLE_MS)
        harness.waitTextContains("No menu items match")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun deepLinkRestaurant_emptyMenuAndMissingRestaurant_renderEmptyStates() {
        // Restaurant with empty categories/items shows "No menu items".
        val device = harness.launchDeepLink("fooddelivery://restaurant/3")
        harness.waitText("Empty Kitchen")
        harness.waitText("No menu items")

        // Nonexistent restaurant id (404) shows "Restaurant not found".
        harness.launchDeepLink("fooddelivery://restaurant/999")
        harness.waitText("Restaurant not found")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    private companion object {
        const val DEBOUNCE_SETTLE_MS = 500L
    }
}
