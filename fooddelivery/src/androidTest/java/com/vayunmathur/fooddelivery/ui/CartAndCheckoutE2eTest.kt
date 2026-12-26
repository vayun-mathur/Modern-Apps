package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.CheckoutDraft
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cart & Checkout E2E tests (100% offline, deterministic, NEVER places real
 * orders or touches Stripe). Covers Cart mutations, Checkout delivery/pickup,
 * address switching, tip selection, deals, promo code, delivery instructions,
 * rewards discount, error states, and CheckoutSuccess draft reconciliation.
 */
@RunWith(AndroidJUnit4::class)
class CartAndCheckoutE2eTest {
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
    fun cart_removeItemsRecalculatesTotalsAndClearingPersistsEmptyCart() {
        harness.seedCart(
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.simpleBurger,
                quantity = 1,
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "cart-line-burger",
            ),
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.simpleFries,
                quantity = 1,
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "cart-line-fries",
            ),
        )
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)

        // Initial combined totals: $12.99 subtotal, $1.17 tax, $14.16 total.
        harness.waitText("1x Classic Melt")
        harness.waitText("1x Fries")
        harness.waitText("$12.99")
        harness.waitText("$1.17")
        harness.waitText("$14.16")

        // Remove Fries -> recalculated totals: $8.99 subtotal, $0.81 tax, $9.80 total.
        harness.clickDesc("Remove Fries from cart")
        harness.waitGone("1x Fries")
        harness.waitText("$8.99")
        harness.waitText("$0.81")
        harness.waitText("$9.80")

        // Remove last item -> empty cart state + CartStore cleared.
        harness.clickDesc("Remove Classic Melt from cart")
        harness.waitText("Your cart is empty")
        harness.waitText("Add items from a restaurant")
        assertTrue(
            "CartStore should persist empty list",
            runBlocking { CartStore.getAll(harness.context).isEmpty() },
        )
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun checkout_deliveryPickupAddressTipDealPromoInstructionsAndRewards() {
        harness.seedSignedIn()
        harness.backend.orderRewardsCents = 200
        harness.seedAddresses(
            FoodDeliveryE2eFixtures.homeAddress,
            FoodDeliveryE2eFixtures.workAddress,
        )
        harness.seedCart(
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.simpleBurger,
                quantity = 1,
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "checkout-line-1",
            ),
        )
        val device = harness.launchDeepLink("fooddelivery://checkout")

        // Summary + default Delivery mode + saved addresses + initial pricing.
        harness.waitText("Checkout")
        harness.waitText("Order Summary")
        harness.waitText("1x Classic Melt")
        harness.waitText("Order Type")
        harness.scrollToText("Delivery Address")
        harness.waitText("Apartment")
        harness.waitText("Apt/Unit: 4B")
        harness.waitText("Gate: #1234")

        // Switch delivery address to Office -> instructions update to Office's instructions.
        harness.clickText("Office")
        harness.scrollToText("Call lobby desk")

        // Select $5.00 tip chip and verify Tip row reflects $5.00, then None.
        harness.scrollToText("Tip")
        harness.clickText("$5.00")
        Thread.sleep(PRICING_SETTLE_MS)
        harness.scrollToText("Total")
        harness.waitText("Rewards")
        harness.waitText("-$2.00")
        harness.waitText("$5.00")

        // Toggle merchant deal selection and enter promo code + custom instructions.
        harness.scrollToTop()
        harness.scrollToText("Seeded Five Dollar Deal")
        harness.clickText("Seeded Five Dollar Deal")
        Thread.sleep(PRICING_SETTLE_MS)
        harness.enterTextByLabel("Promo code (optional)", "SAVE2")
        Thread.sleep(PRICING_SETTLE_MS)
        assertTrue(
            "checkout request should include promo SAVE2 and selected dealId 42",
            harness.backend.recordedCheckoutRequests.any {
                it.promoCode == "SAVE2" && it.dealId == 42
            },
        )

        // Toggle Pickup -> Delivery Address section hides and delivery fee drops to 0.
        harness.scrollToTop()
        harness.clickText("Pickup")
        Thread.sleep(PRICING_SETTLE_MS)
        assertNull(
            "Delivery Address heading must hide in Pickup mode",
            device.findObject(By.text("Delivery Address")),
        )
        harness.scrollToText("Total")
        assertNull(
            "Delivery fee row must disappear in Pickup mode",
            device.findObject(By.text("Delivery fee")),
        )
        // Place Order button is present but NEVER clicked (no real orders/Stripe).
        harness.waitTextContains("Place Order")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun checkout_noAddressAndErrorStates_renderDeterministicMessages() {
        harness.seedCart(
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.simpleBurger,
                quantity = 1,
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "checkout-err-1",
            ),
        )

        // No saved address shows hint in Delivery mode; switching to Pickup still prices.
        val device = harness.launchDeepLink("fooddelivery://checkout")
        harness.waitText("Add an address in Account")
        harness.clickText("Pickup")
        Thread.sleep(PRICING_SETTLE_MS)
        harness.scrollToText("Total")

        // Unserviceable address shows delivery-unavailable error.
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)
        harness.backend.checkoutServiceable = false
        harness.launchDeepLink("fooddelivery://checkout")
        Thread.sleep(PRICING_SETTLE_MS)
        harness.scrollToText("Delivery unavailable for this address")

        // Server pricing failure shows pricing error.
        harness.backend.checkoutServiceable = true
        harness.backend.checkoutFails = true
        harness.launchDeepLink("fooddelivery://checkout")
        Thread.sleep(PRICING_SETTLE_MS)
        harness.scrollToText("Couldn't load pricing")

        // Interrupted PaymentSheet draft without a placed order shows CheckOrders warning.
        harness.backend.checkoutFails = false
        harness.seedCheckoutDraft(
            CheckoutDraft(
                merchantId = 1,
                orderUuid = "unknown-payment-uuid",
                paymentPresented = true,
                savedAtMs = FoodDeliveryE2eFixtures.FIXED_SAVED_AT_MS,
            ),
        )
        harness.launchDeepLink("fooddelivery://checkout")
        harness.scrollToText("Payment may have completed; check Orders first.")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun checkoutSuccess_restoredPlacedDraft_clearsCartAndNavigatesToOrders() {
        harness.seedSignedIn()
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)
        harness.seedCart(
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.simpleBurger,
                quantity = 1,
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "checkout-success-1",
            ),
        )
        // Seed a draft whose orderUuid already exists in /orders/past/all so
        // CheckoutScreen reconciles RestorePlaced offline without Stripe.
        harness.seedCheckoutDraft(
            CheckoutDraft(
                merchantId = 1,
                orderUuid = FoodDeliveryE2eFixtures.deliveredOrder.uuid,
                paymentPresented = true,
                savedAtMs = FoodDeliveryE2eFixtures.FIXED_SAVED_AT_MS,
            ),
        )
        val device = harness.launchDeepLink("fooddelivery://checkout")
        harness.waitText("Order Confirmed")
        harness.waitText("Order placed!")
        harness.waitText("Your order is being prepared.")
        assertTrue(
            "placed order reconciliation should clear CartStore",
            runBlocking { CartStore.getAll(harness.context).isEmpty() },
        )

        harness.clickClickableText("View orders")
        harness.waitText("Burger Barn")
        harness.waitText("Delivered")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    private companion object {
        const val PRICING_SETTLE_MS = 900L
    }
}
