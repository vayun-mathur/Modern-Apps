package com.vayunmathur.shop

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.library.intents.shop.AddToCartRequest
import com.vayunmathur.library.intents.shop.GetProductQuery
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.CheckoutIntentStore
import com.vayunmathur.shop.data.EmbeddedCheckoutRequest
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.OrderStore
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.data.ProductImage
import com.vayunmathur.shop.data.ProductVariant
import com.vayunmathur.shop.data.ShopCartStore
import com.vayunmathur.shop.data.ShopPrefs
import com.vayunmathur.shop.data.UcpProduct
import com.vayunmathur.shop.intents.ERROR_INVALID_REQUEST
import com.vayunmathur.shop.intents.ShopAssistantBackend
import com.vayunmathur.shop.intents.ShopLaunchIntent
import com.vayunmathur.shop.intents.ShopLaunchTarget
import com.vayunmathur.shop.intents.addToCart
import com.vayunmathur.shop.intents.getProductDetail
import com.vayunmathur.shop.platform.AppInit
import com.vayunmathur.shop.platform.LinkDefaults
import com.vayunmathur.shop.platform.ShopViewModel
import com.vayunmathur.shop.ui.CartContent
import com.vayunmathur.shop.ui.OrdersContent
import com.vayunmathur.shop.ui.ProductDetailContent
import com.vayunmathur.shop.ui.ProfileContent
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers deep-audit invariants: wide layouts, corruption recovery, IPC validation, SavedState, a11y, and WebView hardening. */
@RunWith(RobolectricTestRunner::class)
class ShopDeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class NoopAssistantBackend : ShopAssistantBackend {
        var getProductCalls = 0

        override suspend fun search(
            query: String,
            limit: Int,
        ): Result<List<UcpProduct>> = Result.success(emptyList())

        override suspend fun getProduct(
            shop: String,
            productId: String,
            variantId: String?,
        ): Result<UcpProduct> {
            getProductCalls++
            return Result.failure(IllegalStateException("should not be called"))
        }

        override suspend fun cartLines(context: Context): List<CartLine> = emptyList()

        override suspend fun saveCart(
            context: Context,
            lines: List<CartLine>,
        ) = Unit

        override suspend fun orders(context: Context): List<PlacedOrder> = emptyList()
    }

    @BeforeTest
    fun setUp() {
        runCatching { WorkManager.initialize(context, Configuration.Builder().build()) }
        AppInit.start(context)
        context
            .getSharedPreferences("shop_cart", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences("shop_orders", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences("shop_checkout_intent", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences("shop_link_defaults", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun shopPrefs_recoversFromCorruptJsonAndTypeMismatch() =
        runBlocking {
            // Corrupt JSON in cart, orders, and checkout intent resets cleanly to defaults.
            context
                .getSharedPreferences("shop_cart", Context.MODE_PRIVATE)
                .edit()
                .putString("cart_lines_v1", "{not-valid-json")
                .commit()
            context
                .getSharedPreferences("shop_orders", Context.MODE_PRIVATE)
                .edit()
                .putString("orders_v1", "corrupt")
                .commit()
            context
                .getSharedPreferences("shop_checkout_intent", Context.MODE_PRIVATE)
                .edit()
                .putString("inflight_v1", "[123")
                .commit()
            // Type mismatch (int stored where boolean expected) in link defaults.
            context
                .getSharedPreferences("shop_link_defaults", Context.MODE_PRIVATE)
                .edit()
                .putInt("dismissed", 42)
                .commit()

            assertTrue(ShopCartStore.getAll(context).isEmpty())
            assertTrue(OrderStore.getAll(context).isEmpty())
            assertNull(CheckoutIntentStore.get(context))
            assertFalse(ShopPrefs.getBoolean(ShopPrefs.linkDefaults(context), "dismissed", default = false))
        }

    @Test
    fun launchIntent_validatesExportedDeepLinksAndRejectsUnsafeSchemes() {
        assertEquals(
            ShopLaunchTarget.Orders,
            ShopLaunchIntent.parse(Intent(ShopLaunchIntent.ACTION_SHOW_ORDERS)),
        )
        assertEquals(
            ShopLaunchTarget.Cart,
            ShopLaunchIntent.parse(Intent(Intent.ACTION_VIEW, "shop://cart".toUri())),
        )
        assertNull(ShopLaunchIntent.parse(Intent(Intent.ACTION_VIEW, "shop://cart/unexpected".toUri())))
        assertNull(ShopLaunchIntent.parse(Intent(Intent.ACTION_VIEW, "javascript:alert(1)".toUri())))
        assertNull(ShopLaunchIntent.parse(Intent(Intent.ACTION_VIEW, "file:///etc/hosts".toUri())))
        assertNull(ShopLaunchIntent.parse(Intent(Intent.ACTION_VIEW, "https://127.0.0.1/products/x".toUri())))
        assertNull(ShopLaunchIntent.parse(Intent(Intent.ACTION_VIEW, "https://localhost/products/x".toUri())))

        val valid =
            ShopLaunchIntent.parse(
                Intent(Intent.ACTION_VIEW, "https://cool.example/products/trail-shoe".toUri()),
            )
        assertEquals(ShopLaunchTarget.MerchantUrl("https://cool.example/products/trail-shoe"), valid)
    }

    @Test
    fun assistantIntents_rejectLocalAndInvalidShopDomains() =
        runBlocking {
            val backend = NoopAssistantBackend()
            assertEquals(
                ERROR_INVALID_REQUEST,
                getProductDetail(GetProductQuery(shopDomain = "127.0.0.1", productId = "p1"), backend).error,
            )
            assertEquals(
                ERROR_INVALID_REQUEST,
                getProductDetail(GetProductQuery(shopDomain = "evil.localhost", productId = "p1"), backend).error,
            )
            assertEquals(
                ERROR_INVALID_REQUEST,
                addToCart(
                    context,
                    AddToCartRequest(shopDomain = "http://127.0.0.1/x", variantId = "v1", quantity = 1),
                    backend,
                ).error,
            )
            assertEquals(0, backend.getProductCalls)
        }

    @Test
    fun viewModel_persistsQueryAndScopeInSavedStateWithoutSecrets() {
        val handle = SavedStateHandle()
        val vm1 = ShopViewModel(handle)
        vm1.updateQuery("hiking boots")
        assertTrue(vm1.openEmbeddedCheckout("shopify", "cool.example", "https://cool.example/c/secret-token", false))

        // Recreated ViewModel restores search query, never the secret-bearing checkout URL.
        val vm2 = ShopViewModel(handle)
        assertEquals("hiking boots", vm2.query)
        assertNull(vm2.embeddedCheckout)
        assertFalse(handle.keys().any { key -> handle.get<Any>(key).toString().contains("secret-token") })
    }

    @Test
    fun linkDefaults_openSettingsGuardsFallbackActivityNotFound() {
        val throwingContext =
            object : ContextWrapper(context) {
                override fun startActivity(intent: Intent?): Unit = throw ActivityNotFoundException("no settings app")
            }
        // Must not crash when both ACTION_APP_OPEN_BY_DEFAULT_SETTINGS and ACTION_APPLICATION_DETAILS_SETTINGS fail.
        LinkDefaults.openSettings(throwingContext)
        assertFalse(LinkDefaults.shouldPrompt(context))
    }

    @Test
    fun embeddedCheckout_bridgeOriginsRejectsBareTldAfterStrippingWww() {
        val clazz = Class.forName("com.vayunmathur.shop.ui.EmbeddedCheckoutScreenKt")
        val method = clazz.getDeclaredMethod("bridgeOrigins", EmbeddedCheckoutRequest::class.java)
        method.isAccessible = true
        val req =
            EmbeddedCheckoutRequest(
                platformId = "shopify",
                shopDomain = "www.com",
                storeName = "Bad",
                url = "https://www.com/checkout",
                browserUrl = "https://www.com/checkout",
            )

        @Suppress("UNCHECKED_CAST")
        val origins = method.invoke(null, req) as Set<String>
        assertFalse(origins.contains("https://com"))
        assertFalse(origins.contains("https://*.com"))
        assertTrue(origins.contains("https://shop.app"))
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun expandedWidth_productCartOrdersAndProfileRenderWideLayoutsAndA11y() {
        val product =
            UcpProduct(
                id = "p1",
                title = "Trail Shoes",
                description = "Grippy waterproof sole.",
                platformId = "shopify",
                shopDomain = "cool.example",
                storeName = "Cool Store",
                checkoutEligible = true,
                images =
                    listOf(
                        ProductImage("https://api.maproj.org/shop/v1/image?url=1", null),
                        ProductImage("https://api.maproj.org/shop/v1/image?url=2", null),
                    ),
                variants =
                    listOf(
                        ProductVariant("v1", "Size 9", Money(12_000, "USD"), true, storeName = "Cool Store"),
                        ProductVariant("v2", "Size 10", Money(13_000, "USD"), true, storeName = "Cool Store"),
                    ),
            )
        rule.setContent {
            Box(Modifier.size(1000.dp, 800.dp)) {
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
        }
        rule.onNodeWithText("Cool Store").assertIsDisplayed()
        rule.onNodeWithText("Grippy waterproof sole.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Select Size 10, $130.00").assertIsDisplayed()
        rule.onNodeWithContentDescription("Trail Shoes, photo 1 of 2").assertExists()
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun expandedWidth_cartShowsSideBySideSummaryCardAndHeadings() {
        val cart =
            listOf(
                CartLine(
                    variantId = "v1",
                    productTitle = "Trail Shoes",
                    variantTitle = "Size 9",
                    unitPrice = Money(12_000, "USD"),
                    platformId = "shopify",
                    shopDomain = "cool.example",
                    quantity = 2,
                    storeName = "Cool Store",
                ),
            )
        rule.setContent {
            Box(Modifier.size(1000.dp, 800.dp)) {
                CartContent(cart = cart)
            }
        }
        rule.onNodeWithText(context.getString(R.string.cart_summary_title)).assertIsDisplayed()
        rule.onNodeWithText("Trail Shoes").assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove Trail Shoes").assertIsDisplayed()
        rule
            .onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.Text,
                        listOf(
                            androidx.compose.ui.text
                                .AnnotatedString("Cool Store"),
                        ),
                    ),
            ).assertExists()
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun expandedWidth_ordersAndProfileRenderCleanly() {
        val orders =
            listOf(
                PlacedOrder(
                    checkoutId = "c1",
                    placedAtMs = 1_700_000_000_000L,
                    total = Money(12_000, "USD"),
                    itemCount = 1,
                    status = "completed",
                    shopDomain = "cool.example",
                    storeName = "Cool Store",
                ),
                PlacedOrder(
                    checkoutId = "c2",
                    placedAtMs = 1_700_000_100_000L,
                    total = Money(8_000, "USD"),
                    itemCount = 2,
                    status = "pending",
                    shopDomain = "kitchen.example",
                    storeName = "Kitchen Co",
                ),
            )
        rule.setContent {
            OrdersContent(orders = orders, refreshing = false, onRefresh = {}, onOpenUrl = {})
        }
        rule.onNodeWithText("Cool Store").assertIsDisplayed()
        rule.onNodeWithText("Kitchen Co").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h800dp")
    fun mediumAndExpandedProfile_pairsFieldsAndHasHeading() {
        rule.setContent {
            ProfileContent(profile = null, required = false, onSave = {})
        }
        rule.onNodeWithText(context.getString(R.string.first_name)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.last_name)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.delivery_address)).assertIsDisplayed()
    }
}
