package com.vayunmathur.shop.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for shop: product detail refresh, cart quantity increase from detail,
 * empty orders state, profile-edit validation on Profile tab, and merchant product deep link.
 *
 * Uses [ShopE2eHarness] offline backend stub; checkout/payment endpoints are hard-blocked.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        ShopE2eHarness.installBackend()
    }

    @After
    fun tearDown() {
        ShopE2eHarness.restoreBackend()
    }

    @Test
    fun productDetail_seededBackend_showsSeededProduct() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.submitSearch(device, ShopE2eFixtures.SEARCH_TERM)
        ShopE2eHarness.clickText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_TRAIL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PRICE_LABEL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRICE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.SEEDED_DESCRIPTION)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun cartQuantityChange_productDetailIncrease_reflectedInCart() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE, cart = emptyList())
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.submitSearch(device, ShopE2eFixtures.SEARCH_TERM)
        ShopE2eHarness.clickText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_INCREASE_QTY)
        ShopE2eHarness.waitDesc(device, ShopE2eFixtures.DESC_QTY_TWO)
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        device.pressBack()
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_CART)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_LINE_QTY_TWO)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_SUBTOTAL_TWO)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun ordersScreen_noSeededOrders_showsHonestEmptyState() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE, orders = emptyList())
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_ORDERS)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.NO_ORDERS_TEXT)
        assertEquals(0, device.findObjects(By.desc(ShopE2eFixtures.DESC_DELETE)).size)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun profileEdit_clearEmail_showsValidationError() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_PROFILE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.DELIVERY_ADDRESS_HEADING)
        ShopE2eHarness.fillProfileField(
            device = device,
            index = 2,
            label = ShopE2eFixtures.FIELD_EMAIL,
            value = "not-an-email",
            currentValue = ShopE2eFixtures.VALID_PROFILE.email,
        )
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.VALIDATION_EMAIL)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_SAVE)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun merchantDeepLink_explicitComponentProductUrl_opensSeededProduct() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launchViewUrl(ShopE2eFixtures.MERCHANT_PRODUCT_URL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRICE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        ShopE2eHarness.assertForeground(device)
    }
}
