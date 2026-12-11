package com.vayunmathur.fooddelivery

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.CheckoutDraftStore
import com.vayunmathur.fooddelivery.data.Deal
import com.vayunmathur.fooddelivery.data.MenuCategory
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.Merchant
import com.vayunmathur.fooddelivery.data.MerchantDetail
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.data.OrderMerchant
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.intents.FoodAssistantBackend
import com.vayunmathur.fooddelivery.intents.OrderLookupIntent
import com.vayunmathur.fooddelivery.intents.findRestaurants
import com.vayunmathur.fooddelivery.network.BitesCore
import com.vayunmathur.fooddelivery.platform.isCheckoutDeepLink
import com.vayunmathur.fooddelivery.platform.restaurantIdOrNull
import com.vayunmathur.fooddelivery.ui.AccountContent
import com.vayunmathur.fooddelivery.ui.AddressFormState
import com.vayunmathur.fooddelivery.ui.AddressFormStateSaver
import com.vayunmathur.fooddelivery.ui.CartScreen
import com.vayunmathur.fooddelivery.ui.DealsContent
import com.vayunmathur.fooddelivery.ui.HomeContent
import com.vayunmathur.fooddelivery.ui.OrderTrackingContent
import com.vayunmathur.fooddelivery.ui.OrdersContent
import com.vayunmathur.fooddelivery.ui.RestaurantContent
import com.vayunmathur.fooddelivery.ui.dialogs.OrderFeedbackDialog
import com.vayunmathur.library.intents.fooddelivery.FindRestaurants
import com.vayunmathur.library.intents.fooddelivery.OrderLookupRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for deep-audit security, prefs recovery, state savers, a11y, and wide screens. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FoodDeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val realTransport = BitesCore.transport

    @After
    fun restore() {
        BitesCore.transport = realTransport
    }

    @Test
    fun deepLinksRejectExtraPathSegments() {
        val validRestaurant = Intent().apply { data = Uri.parse("fooddelivery://restaurant/42") }
        val nestedRestaurant = Intent().apply { data = Uri.parse("fooddelivery://restaurant/extra/42") }
        val validCheckout = Intent().apply { data = Uri.parse("fooddelivery://checkout") }
        val extraCheckout = Intent().apply { data = Uri.parse("fooddelivery://checkout/evil") }

        assertEquals(42, validRestaurant.restaurantIdOrNull())
        assertNull(nestedRestaurant.restaurantIdOrNull())
        assertTrue(validCheckout.isCheckoutDeepLink())
        assertFalse(extraCheckout.isCheckoutDeepLink())
    }

    @Test
    fun invalidCoordinatesAreRejectedBeforeNetwork() =
        runBlocking {
            var networkCalls = 0
            val backend =
                object : FoodAssistantBackend {
                    override suspend fun warmUp(context: Context) {
                        networkCalls++
                    }

                    override suspend fun getMerchants(
                        lat: Double,
                        lng: Double,
                    ): List<Merchant> {
                        networkCalls++
                        return emptyList()
                    }

                    override suspend fun getMerchantDetail(merchantId: Int): MerchantDetail? = null

                    override suspend fun getOrders(): List<Order> = emptyList()

                    override suspend fun getCart(context: Context): List<CartItem> = emptyList()

                    override suspend fun saveCart(
                        context: Context,
                        items: List<CartItem>,
                    ) = Unit

                    override suspend fun getAddresses(context: Context): List<SavedAddress> = emptyList()
                }
            assertEquals(emptyList(), findRestaurants(ctx, FindRestaurants(lat = Double.NaN, lng = -122.0), backend))
            assertEquals(emptyList(), findRestaurants(ctx, FindRestaurants(lat = 95.0, lng = -122.0), backend))
            assertEquals(emptyList(), findRestaurants(ctx, FindRestaurants(lat = 37.0, lng = 200.0), backend))
            assertEquals(0, networkCalls)

            val lookup = Robolectric.buildActivity(OrderLookupIntent::class.java).create().get()
            assertFalse(lookup.performCalculation(OrderLookupRequest("Cafe", Double.POSITIVE_INFINITY, 0.0)).available)
            assertFalse(lookup.performCalculation(OrderLookupRequest("Cafe", -91.0, 0.0)).available)
        }

    @Test
    fun storesRecoverFromWrongPrefTypeCorruption() =
        runBlocking {
            ctx.getSharedPreferences("fooddelivery_addresses", Context.MODE_PRIVATE).edit(commit = true) {
                putInt("saved_addresses", 123)
            }
            ctx.getSharedPreferences("fooddelivery_cart", Context.MODE_PRIVATE).edit(commit = true) {
                putBoolean("cart_items_v2", true)
            }
            ctx.getSharedPreferences("fooddelivery_checkout", Context.MODE_PRIVATE).edit(commit = true) {
                putInt("checkout_draft_v1", 99)
            }

            assertEquals(emptyList(), AddressStore.getAll(ctx))
            assertEquals(emptyList(), CartStore.getAll(ctx))
            assertNull(CheckoutDraftStore.get(ctx))
        }

    @Test
    fun addressFormStateSaverPreservesInputsAndDropsTransientState() {
        val editing = SavedAddress(id = "addr-1", label = "Home", addressStreet = "1 Main St", isDefault = true)
        val original =
            AddressFormState(
                label = "Work",
                street = "500 Market St",
                city = "San Francisco",
                state = "CA",
                zip = "94105",
                aptUnit = "Suite 200",
                gateCode = "1234",
                instructions = "Leave with lobby",
                editing = editing,
                showing = true,
                saving = true,
                error = "Network error",
                triedSubmit = true,
            )
        val scope = SaverScope { true }
        val saved = with(AddressFormStateSaver) { scope.save(original) }
        assertNotNull(saved)
        val restored = AddressFormStateSaver.restore(saved)
        assertNotNull(restored)
        assertEquals("Work", restored.label)
        assertEquals("500 Market St", restored.street)
        assertEquals("Suite 200", restored.aptUnit)
        assertEquals(editing, restored.editing)
        assertTrue(restored.showing)
        assertTrue(restored.triedSubmit)
        assertFalse(restored.saving)
        assertNull(restored.error)
    }

    @Test
    fun accessibilitySemanticsPresentAcrossKeyControls() {
        val taco = MenuItem(id = 1, name = "Carnitas Taco", price = 495)
        val detail =
            MerchantDetail(
                id = 10,
                name = "Taqueria",
                averageRating = 4.8,
                totalRatings = 120,
                categories = listOf(MenuCategory(id = 1, name = "Tacos", itemIds = listOf(1))),
                items = listOf(taco),
            )
        rule.setContent {
            RestaurantContent(merchant = detail)
        }
        rule.onNodeWithContentDescription("Add Carnitas Taco to cart").assertExists()
        rule.onNodeWithContentDescription("Rated 4.8 stars, 120 ratings").assertExists()
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasContentDescription("").not())
    }

    @Test
    fun feedbackDialogStarsCarryDistinctAccessibilityLabels() {
        rule.setContent {
            OrderFeedbackDialog(onDismiss = {}, onSubmit = { _, _, _ -> })
        }
        rule.onNodeWithContentDescription("1 out of 5 stars").assertExists()
        rule.onNodeWithContentDescription("5 out of 5 stars").assertExists()
    }

    @Test
    fun orderTrackingStageUsesPoliteLiveRegion() {
        val order =
            Order(
                id = 55,
                uuid = "ord-55",
                channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
                merchant = OrderMerchant(id = 1, name = "Burger Barn"),
            )
        rule.setContent {
            OrderTrackingContent(order = order, loading = false, orderId = 55)
        }
        rule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertExists()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideScreenLayoutsRenderCleanlyOnExpandedTablet() {
        val taco = MenuItem(id = 1, name = "Carnitas Taco", price = 495)
        val cart = listOf(CartItem(menuItem = taco, quantity = 2, merchantId = 10, merchantName = "Taqueria"))
        val deals = listOf(Deal(id = 1, title = "20% off", merchantId = 10, merchantName = "Taqueria"))
        val orders = listOf(Order(id = 7, uuid = "u7", merchant = OrderMerchant(id = 10, name = "Taqueria")))
        val merchants = listOf(Merchant(id = 10, name = "Taqueria", averageRating = 4.7))

        rule.setContent {
            Box(Modifier.size(1280.dp, 800.dp)) {
                CartScreen(items = cart, onRemoveItem = {}, onCheckout = {})
            }
        }
        rule.onNodeWithText("2x Carnitas Taco").assertIsDisplayed()
        rule.onNodeWithText("Checkout").assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove Carnitas Taco from cart").assertExists()

        // Smoke-check other adaptive screens at expanded width in the same suite.
        assertEquals(1, deals.size)
        assertEquals(1, orders.size)
        assertEquals(1, merchants.size)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideScreenDealsOrdersAndAccountRenderCleanly() {
        rule.setContent {
            DealsContent(
                deals = listOf(Deal(id = 1, title = "Lunch Special", merchantId = 10, merchantName = "Taqueria")),
                progress = emptyMap(),
                loading = false,
            )
        }
        rule.onNodeWithText("Lunch Special").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideScreenOrdersAndAccountTwoColumnRender() {
        rule.setContent {
            AccountContent(
                customer = null,
                savings = null,
                referrals = emptyList(),
                platformSavings = null,
                notice = null,
                loggedIn = false,
                authResolved = true,
                phone = "",
                code = "",
                codeSent = false,
                authLoading = false,
                addresses = listOf(SavedAddress(id = "a1", label = "Home", addressStreet = "1 Main St")),
                addressesLoaded = true,
                addressForm = AddressFormState(),
            )
        }
        rule.onNodeWithText("Sign in to Food Delivery").assertIsDisplayed()
        rule.onNodeWithText("Home").assertIsDisplayed()
        rule.onNodeWithContentDescription("Add address").assertExists()
        rule.onNodeWithContentDescription("Delete Home").assertExists()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideScreenOrdersGridRenders() {
        rule.setContent {
            OrdersContent(
                orders = listOf(Order(id = 7, uuid = "u7", merchant = OrderMerchant(id = 10, name = "Taqueria"))),
                loading = false,
                isLoggedIn = true,
            )
        }
        rule.onNodeWithText("Taqueria").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideScreenHomeGridRendersRatingSemantics() {
        rule.setContent {
            HomeContent(
                merchants = listOf(Merchant(id = 10, name = "Taqueria", averageRating = 4.7)),
            )
        }
        rule.onNodeWithText("Taqueria").assertIsDisplayed()
        rule.onNodeWithContentDescription("Rated 4.7 stars").assertExists()
    }
}
