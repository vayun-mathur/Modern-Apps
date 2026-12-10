package com.vayunmathur.shop

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.CatalogOptionSelection
import com.vayunmathur.shop.data.CheckoutInputs
import com.vayunmathur.shop.data.CheckoutIntentStore
import com.vayunmathur.shop.data.InFlightCheckout
import com.vayunmathur.shop.data.MerchantListing
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.OrderStatusQuery
import com.vayunmathur.shop.data.OrderStore
import com.vayunmathur.shop.data.OrderTracking
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.data.ProductImage
import com.vayunmathur.shop.data.ProductVariant
import com.vayunmathur.shop.data.UcpCheckout
import com.vayunmathur.shop.data.UcpProduct
import com.vayunmathur.shop.domain.EcAction
import com.vayunmathur.shop.domain.EmbeddedCheckout
import com.vayunmathur.shop.network.ShopBackend
import com.vayunmathur.shop.platform.AppInit
import com.vayunmathur.shop.platform.ShopViewModel
import com.vayunmathur.shop.ui.OrdersContent
import com.vayunmathur.shop.ui.ProductDetailContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ShopBugAuditTest {

    @get:Rule val rule = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeBackend : ShopBackend {
        var merchantHook: (suspend (String) -> MerchantListing?) = { null }
        override suspend fun search(query: String, shop: String?, limit: Int, country: String) =
            Result.success(emptyList<UcpProduct>())
        override suspend fun getProduct(
            shop: String, productId: String, variantId: String?,
            title: String?, selectedOptions: List<CatalogOptionSelection>,
        ) = Result.failure<UcpProduct>(IllegalStateException("none"))
        override suspend fun getProductByHandle(shop: String, handle: String) =
            Result.failure<UcpProduct>(IllegalStateException("none"))
        override suspend fun createCheckout(
            shop: String, lines: List<CartLine>, inputs: CheckoutInputs, idempotencyKey: String,
        ) = Result.failure<UcpCheckout>(IllegalStateException("none"))
        override suspend fun getCheckout(shop: String, sessionId: String) =
            Result.failure<UcpCheckout>(IllegalStateException("none"))
        override suspend fun updateCheckout(
            shop: String, sessionId: String, lines: List<CartLine>, inputs: CheckoutInputs, idempotencyKey: String,
        ) = Result.failure<UcpCheckout>(IllegalStateException("none"))
        override suspend fun orderStatus(orders: List<OrderStatusQuery>) =
            Result.success(emptyMap<String, OrderTracking>())
        override suspend fun merchantFor(host: String) = Result.success(merchantHook(host))
    }

    @BeforeTest
    fun setUp() {
        runCatching { WorkManager.initialize(context, Configuration.Builder().build()) }
        AppInit.start(context)
        context.getSharedPreferences("shop_cart", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("shop_orders", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("shop_checkout_intent", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(condition(), "condition not met")
    }

    @Test
    fun embeddedUrl_insertsQueryParamsBeforeFragment() {
        val url = EmbeddedCheckout.embeddedUrl("https://shop.example/c/123#step1", dark = true)
        assertEquals(
            "https://shop.example/c/123?ec_version=${EmbeddedCheckout.VERSION}&ec_color_scheme=dark&ec_delegate=window.open#step1",
            url,
        )
        val withQuery = EmbeddedCheckout.embeddedUrl("https://shop.example/c/123?a=1#done", dark = false)
        assertEquals(
            "https://shop.example/c/123?a=1&ec_version=${EmbeddedCheckout.VERSION}&ec_color_scheme=light&ec_delegate=window.open#done",
            withQuery,
        )
    }

    @Test
    fun embeddedCheckoutHandle_ignoresNonPrimitiveMethodWithoutThrowing() {
        assertEquals(EcAction.Ignore, EmbeddedCheckout.handle("""{"method":{"bad":1},"id":1}"""))
        assertEquals(EcAction.Ignore, EmbeddedCheckout.handle("""{"method":["arr"],"id":1}"""))
    }

    @Test
    fun productDetailContent_duplicateImageUrlsDoNotCrash() {
        val product = UcpProduct(
            id = "p1",
            title = "Widget",
            platformId = "shopify",
            shopDomain = "shop.example",
            storeName = "Shop",
            checkoutEligible = true,
            images = listOf(
                ProductImage("https://cdn.shopify.com/same.png", "A"),
                ProductImage("https://cdn.shopify.com/same.png", "B"),
            ),
            variants = listOf(
                ProductVariant(id = "v1", title = "Default", price = Money(1000, "USD"), available = true),
            ),
        )
        rule.setContent {
            ProductDetailContent(
                product = product,
                selectedVariantId = "v1",
                quantity = 1,
                loading = false,
                verified = true,
                failure = null,
                onSelectVariant = {},
                onQuantityChange = {},
                onRetry = {},
                onAddToCart = {},
                onBuyNow = {},
                onOpenUrl = {},
            )
        }
        rule.onNodeWithText("$10.00").assertExists()
    }

    @Test
    fun ordersContent_duplicateOrderKeysDoNotCrash() {
        val duplicate = PlacedOrder(
            checkoutId = "chk_1",
            placedAtMs = 1_700_000_000_000L,
            total = Money(2500, "USD"),
            itemCount = 1,
            shopDomain = "shop.example",
            storeName = "Shop",
            status = "pending",
        )
        rule.setContent {
            OrdersContent(
                orders = listOf(duplicate, duplicate),
                refreshing = false,
                onRefresh = {},
                onOpenUrl = {},
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun deleteOrder_clearsMatchingInFlightCheckoutIntent() {
        val vm = ShopViewModel(FakeBackend())
        val pending = PlacedOrder(
            checkoutId = "chk_del",
            placedAtMs = 1_700_000_000_000L,
            total = Money(1200, "USD"),
            itemCount = 1,
            platformId = "shopify",
            shopDomain = "shop.example",
            storeName = "Shop",
            status = "pending",
        )
        runBlocking {
            OrderStore.add(context, pending)
            CheckoutIntentStore.save(
                context,
                InFlightCheckout(
                    intent = "intent-1",
                    platformId = "shopify",
                    shopDomain = "shop.example",
                    checkoutId = "chk_del",
                    status = InFlightCheckout.STATUS_PENDING,
                    createdAtMs = 1_700_000_000_000L,
                ),
            )
        }
        vm.deleteOrder(pending, context)
        await { runBlocking { CheckoutIntentStore.get(context) } == null }
        assertNull(runBlocking { CheckoutIntentStore.get(context) })
    }

    @Test
    fun openLink_cancelsSupersededLinkLookup() {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend()
        backend.merchantHook = { host ->
            if (host == "old.example") {
                gate.await()
                MerchantListing("m1", "Old Store", "old.example", "https://old.example")
            } else {
                MerchantListing("m2", "New Store", "new.example", "https://new.example")
            }
        }
        val vm = ShopViewModel(backend)
        vm.openLink("https://old.example/collections/all")
        vm.openLink("https://new.example/collections/all")
        await { vm.scopeDomain == "new.example" }
        gate.complete(Unit)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("new.example", vm.scopeDomain)
        assertEquals("New Store", vm.scopeName)
    }

    @Test
    fun addToCart_updatesPriceSnapshotWhenMergingExistingLine() {
        val vm = ShopViewModel(FakeBackend())
        val initial = UcpProduct(
            id = "p1", title = "Mug", platformId = "shopify", shopDomain = "mug.example",
            storeName = "Mug Co", checkoutEligible = true,
            variants = listOf(ProductVariant("v1", "Blue", Money(1000, "USD"), available = true)),
        )
        val repriced = initial.copy(
            variants = listOf(ProductVariant("v1", "Blue", Money(1250, "USD"), available = true)),
        )
        vm.addToCart(initial, "v1", 1, context)
        vm.addToCart(repriced, "v1", 2, context)
        assertEquals(1, vm.cart.size)
        assertEquals(3, vm.cart.single().quantity)
        assertEquals(1250L, vm.cart.single().unitPrice.amount)
    }
}
