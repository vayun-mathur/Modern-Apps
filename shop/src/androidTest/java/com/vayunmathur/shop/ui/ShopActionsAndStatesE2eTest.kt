package com.vayunmathur.shop.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.shop.MainActivity
import com.vayunmathur.shop.network.BackendRawResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Expanded deterministic E2E coverage for `:shop` across all user actions and states:
 * 1. ProfileSetup lock, required/email/phone validation, unlock -> Search, persistence, and
 *    deferred deep-link resolution after the gate lifts.
 * 2. Search tab initial prompt, empty results, error + retry recovery, query clear,
 *    merchant-scoped search chip + dismissal, and multi-variant picker + quantity stepper.
 * 3. Cart tab empty state, multi-store seeded cart with totals, quantity accumulation,
 *    item removal, empty transition, persistence across relaunch, and `shop://cart` deep link.
 * 4. Orders tab empty state, seeded pending (deletable) vs completed (non-deletable) orders,
 *    tracking/shipment/refund display, deletion persistence across relaunch, and `ACTION_SHOW_ORDERS`.
 * 5. Profile tab edit + save + cold-relaunch persistence, and optional delivery-address validation.
 *
 * Offline-only via [ShopE2eHarness]; live checkout and payment endpoints are never called.
 */
@RunWith(AndroidJUnit4::class)
class ShopActionsAndStatesE2eTest {
    @Before
    fun setUp() {
        ShopE2eHarness.installBackend()
    }

    @After
    fun tearDown() {
        ShopE2eHarness.restoreBackend()
    }

    // -- 1. ProfileSetup lock & validation -> Search tab ----------------------

    @Test
    fun profileSetup_lockAndValidation_enforcesRulesAndPersistsUnlock() {
        ShopE2eHarness.resetState(profile = null)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        assertNull("Cart tab must be absent behind gate", device.findObject(By.text(ShopE2eFixtures.TAB_CART)))
        assertNull("Orders tab must be absent behind gate", device.findObject(By.text(ShopE2eFixtures.TAB_ORDERS)))

        // Missing required fields keeps Continue disabled.
        ShopE2eHarness.fillProfileField(device, 0, ShopE2eFixtures.FIELD_FIRST_NAME, "Ada")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.VALIDATION_MISSING)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_CONTINUE)

        // Invalid email shows email validation error.
        ShopE2eHarness.scrollUpToText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        ShopE2eHarness.fillProfileField(device, 1, ShopE2eFixtures.FIELD_LAST_NAME, "Lovelace")
        ShopE2eHarness.fillProfileField(device, 2, ShopE2eFixtures.FIELD_EMAIL, "bad-email")
        ShopE2eHarness.fillProfileField(device, 3, ShopE2eFixtures.FIELD_PHONE, "+14155550123")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.VALIDATION_EMAIL)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_CONTINUE)

        // Invalid phone (non-international) shows phone validation error.
        ShopE2eHarness.scrollUpToText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        ShopE2eHarness.fillProfileField(device, 2, ShopE2eFixtures.FIELD_EMAIL, "ada@example.com", "bad-email")
        ShopE2eHarness.fillProfileField(device, 3, ShopE2eFixtures.FIELD_PHONE, "5551234", "+14155550123")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.VALIDATION_PHONE)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_CONTINUE)

        // Valid required fields enable Continue and unlock Search.
        ShopE2eHarness.scrollUpToText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        ShopE2eHarness.fillProfileField(device, 3, ShopE2eFixtures.FIELD_PHONE, "+14155550123", "5551234")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.BUTTON_CONTINUE)
        ShopE2eHarness.waitGoneText(device, ShopE2eFixtures.VALIDATION_PHONE)
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_CONTINUE)

        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        assertNull(
            "ProfileSetup heading must be gone after unlock",
            device.findObject(By.text(ShopE2eFixtures.PROFILE_SETUP_HEADING)),
        )

        // Cold relaunch skips ProfileSetup and opens directly to Search.
        ShopE2eHarness.relaunch(device)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        assertNull(
            "ProfileSetup must not reappear after cold relaunch",
            device.findObject(By.text(ShopE2eFixtures.PROFILE_SETUP_HEADING)),
        )
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun profileSetup_deferredCartDeepLink_resolvesAfterGateLifts() {
        ShopE2eHarness.resetState(profile = null, cart = emptyList())
        val device = ShopE2eHarness.launchViewUrl(ShopE2eFixtures.CART_DEEP_LINK)
        // Gate stays locked while profile is incomplete.
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        assertNull("Cart must stay blocked behind ProfileSetup", device.findObject(By.text(ShopE2eFixtures.CART_EMPTY)))

        ShopE2eHarness.completeProfileSetup(device)
        // Deferred shop://cart handoff resolves immediately once the gate lifts.
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_EMPTY)
        ShopE2eHarness.assertForeground(device)
    }

    // -- 2. Search tab & product detail states/actions ------------------------

    @Test
    fun searchTab_emptyErrorRetryAndClearQuery_transitionsCleanly() {
        val flakyCalls = AtomicInteger(0)
        ShopE2eHarness.installBackend { _, url, _ ->
            when {
                url.contains("/search") && url.contains("missing-item") ->
                    ShopE2eHarness.okJson(ShopE2eFixtures.EMPTY_SEARCH_JSON)
                url.contains("/search") && url.contains("flaky-query") -> {
                    if (flakyCalls.getAndIncrement() == 0) {
                        BackendRawResponse(503, ShopE2eFixtures.SERVER_ERROR_JSON, emptyMap(), null)
                    } else {
                        ShopE2eHarness.okJson(ShopE2eFixtures.SEEDED_SEARCH_JSON)
                    }
                }
                url.contains("/orders/status") -> ShopE2eHarness.okJson(ShopE2eFixtures.EMPTY_ORDER_STATUS_JSON)
                else -> BackendRawResponse(404, "{}", emptyMap(), null)
            }
        }
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_MESSAGE)

        // No-results state echoes query.
        ShopE2eHarness.submitSearch(device, "missing-item")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_NO_PRODUCTS)
        ShopE2eHarness.waitText(device, "No matches for \"missing-item\"")

        // Clear query button removes active text and hides itself.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_CLOSE)
        ShopE2eHarness.waitGoneDesc(device, ShopE2eFixtures.DESC_CLOSE)

        // Error state + Retry recovery.
        ShopE2eHarness.submitSearch(device, "flaky-query")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_FAILED)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_RETRY)
        ShopE2eHarness.clickText(device, ShopE2eFixtures.BUTTON_RETRY)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun searchTab_merchantScopedLink_showsDismissibleChipAndRestoresFullSearch() {
        ShopE2eHarness.installBackend { _, url, _ ->
            when {
                url.contains("/merchant") -> ShopE2eHarness.okJson(ShopE2eFixtures.TRAIL_MERCHANT_JSON)
                url.contains("/search") && url.contains("shop=shop.example.com") ->
                    ShopE2eHarness.okJson(ShopE2eFixtures.SCOPED_SEARCH_JSON)
                url.contains("/search") -> ShopE2eHarness.okJson(ShopE2eFixtures.UNSCOPED_SEARCH_JSON)
                url.contains("/orders/status") -> ShopE2eHarness.okJson(ShopE2eFixtures.EMPTY_ORDER_STATUS_JSON)
                else -> BackendRawResponse(404, "{}", emptyMap(), null)
            }
        }
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launchViewUrl(ShopE2eFixtures.MERCHANT_SEARCH_URL)

        ShopE2eHarness.waitText(device, ShopE2eFixtures.SCOPE_CHIP_TRAIL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SCOPED_PRODUCT_TITLE)

        // Clearing the store scope chip removes the chip and runs a full unscoped search.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_CLEAR_SCOPE_TRAIL)
        ShopE2eHarness.waitGoneText(device, ShopE2eFixtures.SCOPE_CHIP_TRAIL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.UNSCOPED_PRODUCT_TITLE)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun productDetail_variantSelectionAndQuantityStepper_addsSelectedVariantToCart() {
        ShopE2eHarness.installBackend { _, url, _ ->
            when {
                url.contains("/search") -> ShopE2eHarness.okJson(ShopE2eFixtures.MULTI_VARIANT_SEARCH_JSON)
                url.contains("/product") -> ShopE2eHarness.okJson(ShopE2eFixtures.MULTI_VARIANT_PRODUCT_JSON)
                url.contains("/orders/status") -> ShopE2eHarness.okJson(ShopE2eFixtures.EMPTY_ORDER_STATUS_JSON)
                else -> BackendRawResponse(404, "{}", emptyMap(), null)
            }
        }
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE, cart = emptyList())
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.submitSearch(device, "pack")
        ShopE2eHarness.clickText(device, ShopE2eFixtures.PACK_TITLE)

        ShopE2eHarness.waitText(device, ShopE2eFixtures.OPTIONS_LABEL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_VARIANT_SMALL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_VARIANT_LARGE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_VARIANT_XL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.OUT_OF_STOCK)

        // Select Large ($60.00), bump quantity 1 -> 2 -> 3, then decrement 3 -> 2.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_SELECT_LARGE_PACK)
        ShopE2eHarness.waitDesc(device, ShopE2eFixtures.DESC_SELECTED_LARGE_PACK)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_PRICE_LARGE)

        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_INCREASE_QTY)
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_INCREASE_QTY)
        ShopE2eHarness.waitDesc(device, ShopE2eFixtures.DESC_QTY_THREE)
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_DECREASE_QTY)
        ShopE2eHarness.waitDesc(device, ShopE2eFixtures.DESC_QTY_TWO)

        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        device.pressBack()
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_CART)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_VARIANT_LARGE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_CART_QTY_TWO)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.PACK_SUBTOTAL_TWO)
        ShopE2eHarness.assertForeground(device)
    }

    // -- 3. Cart tab empty & seeded with quantity / remove --------------------

    @Test
    fun cartTab_emptyState_showsEmptyPromptWithoutCheckout() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE, cart = emptyList())
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_CART)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_EMPTY)
        assertNull(
            "Checkout button must not show on empty cart",
            device.findObject(By.text(ShopE2eFixtures.BUTTON_CHECKOUT)),
        )
        assertNull(
            "Subtotal must not show on empty cart",
            device.findObject(By.text(ShopE2eFixtures.ESTIMATED_SUBTOTAL)),
        )
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun cartTab_seededMultiStore_removeUpdatesTotalsPersistsAndEmpties() {
        ShopE2eHarness.resetState(
            profile = ShopE2eFixtures.VALID_PROFILE,
            cart = listOf(ShopE2eFixtures.SEEDED_CART_TRAIL_SHOE, ShopE2eFixtures.SEEDED_CART_CAMP_MUG),
        )
        val device = ShopE2eHarness.launchViewUrl(ShopE2eFixtures.CART_DEEP_LINK)

        // Multi-store grouping, per-store checkout labels (never clicked!), and combined subtotal.
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_TRAIL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_LINE_QTY_TWO)
        ShopE2eHarness.waitText(device, "Checkout with ${ShopE2eFixtures.STORE_TRAIL}")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_CAMP)
        ShopE2eHarness.waitText(device, "Camp Mug")
        ShopE2eHarness.waitText(device, "$25.00 × 1")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.ESTIMATED_SUBTOTAL)
        ShopE2eHarness.waitText(device, "$125.00")

        // Remove Trail Store line: subtotal drops to $25.00 and single-store label becomes "Checkout".
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_REMOVE_TRAIL_SHOE)
        ShopE2eHarness.waitGoneText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, "$25.00")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_CHECKOUT)
        ShopE2eHarness.awaitCartPersisted(expectedSize = 1)

        // Cold relaunch confirms removal persisted.
        ShopE2eHarness.relaunch(device)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_CART)
        ShopE2eHarness.waitText(device, "Camp Mug")
        assertNull(
            "Removed cart line reappeared after relaunch",
            device.findObject(By.text(ShopE2eFixtures.SEEDED_PRODUCT_TITLE)),
        )

        // Remove final line transitions to empty cart state.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_REMOVE_CAMP_MUG)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_EMPTY)
        ShopE2eHarness.awaitCartPersisted(expectedSize = 0)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun cartTab_addSameVariantTwice_accumulatesQuantityAndRemoveEmpties() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE, cart = emptyList())
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.submitSearch(device, ShopE2eFixtures.SEARCH_TERM)
        ShopE2eHarness.clickText(device, ShopE2eFixtures.SEEDED_PRODUCT_TITLE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)

        // Quantity 2 added twice -> accumulated quantity 4 ($200.00).
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_INCREASE_QTY)
        ShopE2eHarness.waitDesc(device, ShopE2eFixtures.DESC_QTY_TWO)
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_ADD_TO_CART)
        device.pressBack()

        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_CART)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_LINE_QTY_FOUR)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_SUBTOTAL_FOUR)

        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_REMOVE_TRAIL_SHOE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.CART_EMPTY)
        ShopE2eHarness.assertForeground(device)
    }

    // -- 4. Orders tab empty & seeded pending-deletable vs completed ----------

    @Test
    fun ordersTab_seededPendingAndCompleted_pendingDeletableCompletedNonDeletable() {
        ShopE2eHarness.resetState(
            profile = ShopE2eFixtures.VALID_PROFILE,
            orders = listOf(ShopE2eFixtures.PENDING_ORDER, ShopE2eFixtures.COMPLETED_ORDER),
        )
        val device = ShopE2eHarness.launchAction(MainActivity.ACTION_SHOW_ORDERS)

        // Pending (in-progress) order renders its store, summary, status, and browser CTA (never clicked!).
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_TRAIL)
        ShopE2eHarness.waitText(device, "1 item · $50.00")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STATUS_PENDING)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_CONTINUE_IN_BROWSER)

        // Completed order renders tracking label, summary, status, refund, shipment, and buttons (never clicked!).
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.STORE_KITCHEN)
        ShopE2eHarness.waitText(device, "#1042")
        ShopE2eHarness.waitText(device, "2 items · $120.00")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STATUS_SHIPPED)
        ShopE2eHarness.waitText(device, "Refunded $5.00")
        ShopE2eHarness.scrollDownToText(device, "1Z999AA101")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_TRACK_PACKAGE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_VIEW_ORDER)

        // Scroll back to top: exactly ONE Delete icon exists (only on the pending order).
        ShopE2eHarness.scrollUpToText(device, ShopE2eFixtures.STORE_TRAIL)
        assertEquals(
            "expected exactly one Delete icon for the single pending order",
            1,
            device.findObjects(By.desc(ShopE2eFixtures.DESC_DELETE)).size,
        )

        // Delete the pending order: it disappears, completed order stays with zero Delete icons.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_DELETE)
        ShopE2eHarness.waitGoneText(device, ShopE2eFixtures.STORE_TRAIL)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_KITCHEN)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STATUS_SHIPPED)
        assertEquals(
            "completed order must not show a Delete icon",
            0,
            device.findObjects(By.desc(ShopE2eFixtures.DESC_DELETE)).size,
        )

        // Cold relaunch confirms pending deletion persisted and completed order stays non-deletable.
        ShopE2eHarness.relaunch(device)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_ORDERS)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_KITCHEN)
        assertNull(
            "Deleted pending order reappeared after relaunch",
            device.findObject(By.text(ShopE2eFixtures.STORE_TRAIL)),
        )
        assertEquals(0, device.findObjects(By.desc(ShopE2eFixtures.DESC_DELETE)).size)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun ordersTab_deleteOnlyPendingOrder_transitionsToEmptyState() {
        ShopE2eHarness.resetState(
            profile = ShopE2eFixtures.VALID_PROFILE,
            orders = listOf(ShopE2eFixtures.PENDING_ORDER),
        )
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_ORDERS)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_TRAIL)
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_DELETE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.NO_ORDERS_TEXT)
        ShopE2eHarness.assertForeground(device)
    }

    // -- 5. Profile tab edit, validation & persistence ------------------------

    @Test
    fun profileTab_editAndSave_persistsAcrossColdRelaunch() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_PROFILE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.DELIVERY_ADDRESS_HEADING)

        // Unchanged profile keeps Save disabled.
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_SAVE)

        // Edit all four required fields and save.
        ShopE2eHarness.scrollUpToTop(device)
        ShopE2eHarness.fillProfileField(device, 0, ShopE2eFixtures.FIELD_FIRST_NAME, "Grace", "Ada")
        ShopE2eHarness.fillProfileField(device, 1, ShopE2eFixtures.FIELD_LAST_NAME, "Hopper", "Lovelace")
        ShopE2eHarness.fillProfileField(device, 2, ShopE2eFixtures.FIELD_EMAIL, "grace@example.com", "ada@example.com")
        ShopE2eHarness.fillProfileField(device, 3, ShopE2eFixtures.FIELD_PHONE, "+14155550199", "+14155550123")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.BUTTON_SAVE)
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_SAVE)
        // Save flips back to disabled once ProfileRepository emits the committed row.
        ShopE2eHarness.waitButtonDisabled(device, ShopE2eFixtures.BUTTON_SAVE)

        // Cold relaunch and reopen Profile tab: every edited field persisted in SQLCipher Room.
        ShopE2eHarness.relaunch(device)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_PROFILE)
        ShopE2eHarness.waitText(device, "Grace")
        ShopE2eHarness.waitText(device, "Hopper")
        ShopE2eHarness.waitText(device, "grace@example.com")
        ShopE2eHarness.waitText(device, "+14155550199")
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun profileTab_deliveryAddressValidationAndPersistence_enforcesCompleteAddress() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE)
        val device = ShopE2eHarness.launch()
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_PROFILE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.DELIVERY_ADDRESS_HEADING)

        // Partial address (street only) requires street, city, and two-letter country code.
        ShopE2eHarness.fillAddressField(device, 0, ShopE2eFixtures.FIELD_STREET, "123 Main St")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.VALIDATION_ADDRESS_CORE)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_SAVE)

        // US address without state & postal code requires region + postal code.
        ShopE2eHarness.scrollUpToText(device, ShopE2eFixtures.DELIVERY_ADDRESS_HEADING)
        ShopE2eHarness.fillAddressField(device, 2, ShopE2eFixtures.FIELD_CITY, "Austin")
        ShopE2eHarness.fillAddressField(device, 4, ShopE2eFixtures.FIELD_COUNTRY, "US")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.VALIDATION_ADDRESS_REGION)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_SAVE)

        // Complete US address clears error, enables Save, and persists across relaunch.
        ShopE2eHarness.scrollUpToText(device, ShopE2eFixtures.DELIVERY_ADDRESS_HEADING)
        ShopE2eHarness.fillAddressField(device, 3, ShopE2eFixtures.FIELD_STATE, "TX")
        ShopE2eHarness.fillAddressField(device, 5, ShopE2eFixtures.FIELD_POSTAL, "78701")
        ShopE2eHarness.scrollDownToText(device, ShopE2eFixtures.BUTTON_SAVE)
        ShopE2eHarness.waitGoneText(device, ShopE2eFixtures.VALIDATION_ADDRESS_REGION)
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_SAVE)
        ShopE2eHarness.waitButtonDisabled(device, ShopE2eFixtures.BUTTON_SAVE)

        ShopE2eHarness.relaunch(device)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_PROFILE)
        ShopE2eHarness.scrollDownToText(device, "123 Main St")
        ShopE2eHarness.scrollDownToText(device, "Austin")
        ShopE2eHarness.scrollDownToText(device, "78701")
        ShopE2eHarness.assertForeground(device)
    }
}
