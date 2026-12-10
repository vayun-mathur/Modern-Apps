package com.vayunmathur.shop.ui

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconReceipt
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.shop.R
import com.vayunmathur.shop.Route
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.OrderTracking
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.data.ProductVariant
import com.vayunmathur.shop.data.ShopProfile
import com.vayunmathur.shop.data.UcpProduct

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Store listing images for `:shop`. See `common-conventions-preview-metadata`.
 *
 * Search results and cart lines are fixture data with empty image URLs: `AsyncImage`
 * needs a real `Context` and a network round-trip that a static preview never waits
 * for, so a URL here would buy an empty box at best and a Layoutlib failure at worst —
 * the card layouts already degrade to text-only when there is no image.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in
 * Studio but is not collected as a screenshot test. Previews must also be class
 * members, not top-level functions. Order comes from the function names
 * (Preview1…, Preview2…).
 */
class MetadataPreviews {

    private val variants = listOf(
        ProductVariant(
            id = "gid://shopify/ProductVariant/11",
            title = "9 / Blue",
            price = Money(12999, "USD"),
            optionValues = listOf("9", "Blue"),
            sku = "TR-9-BLUE",
        ),
        ProductVariant(
            id = "gid://shopify/ProductVariant/12",
            title = "10 / Blue",
            price = Money(14999, "USD"),
            optionValues = listOf("10", "Blue"),
        ),
    )

    private val products = listOf(
        UcpProduct(
            id = "gid://shopify/Product/1",
            title = "Trail Runner",
            description = "Grippy shoes for muddy miles",
            priceRange = Money(12999, "USD"),
            priceRangeMax = Money(14999, "USD"),
            platformId = "shopify",
            shopDomain = "example.myshopify.com",
            storeName = "Trail Co.",
            variants = variants,
            checkoutEligible = true,
        ),
        UcpProduct(
            id = "gid://shopify/Product/2",
            title = "Wool Overshirt",
            description = "Heavyweight merino flannel",
            priceRange = Money(18900, "USD"),
            priceRangeMax = Money(18900, "USD"),
            platformId = "shopify",
            shopDomain = "example.myshopify.com",
            storeName = "Trail Co.",
            variants = listOf(
                ProductVariant(
                    id = "gid://shopify/ProductVariant/21",
                    title = "M / Charcoal",
                    price = Money(18900, "USD"),
                ),
            ),
            checkoutEligible = false,
        ),
    )

    private val cart = listOf(
        CartLine(
            variantId = "gid://shopify/ProductVariant/11",
            productTitle = "Trail Runner",
            variantTitle = "9 / Blue",
            unitPrice = Money(12999, "USD"),
            platformId = "shopify",
            shopDomain = "example.myshopify.com",
            storeName = "Trail Co.",
            quantity = 1,
        ),
        CartLine(
            variantId = "gid://shopify/ProductVariant/21",
            productTitle = "Wool Overshirt",
            variantTitle = "M / Charcoal",
            unitPrice = Money(18900, "USD"),
            platformId = "shopify",
            shopDomain = "example.myshopify.com",
            storeName = "Trail Co.",
            quantity = 2,
        ),
    )

    @PreviewTest
    @Preview(name = "1-search", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Search() {
        DynamicTheme(darkTheme = false) {
            SearchContent(
                query = "trail shoes",
                onQueryChange = {},
                searching = false,
                results = products,
                onSearch = {},
                onProductClick = { _, _, _ -> },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-cart", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Cart() {
        DynamicTheme(darkTheme = false) {
            AppScaffold(title = stringResource(R.string.cart)) { padding ->
                CartContent(cart = cart, modifier = Modifier.fillMaxSize().padding(padding))
            }
        }
    }

    @PreviewTest
    @Preview(name = "4-profile-setup", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4ProfileSetup() {
        DynamicTheme(darkTheme = false) {
            ProfileContent(profile = null, required = true, onSave = {})
        }
    }

    @PreviewTest
    @Preview(name = "5-profile", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Profile() {
        DynamicTheme(darkTheme = false) {
            ProfileContent(
                profile = ShopProfile(
                    firstName = "Ada", lastName = "Lovelace", email = "ada@example.com",
                    phone = "+14155550123", city = "London", country = "GB",
                ),
                required = false,
                onSave = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-orders", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Orders() {
        DynamicTheme(darkTheme = false) {
            OrdersContent(
                orders = listOf(
                    PlacedOrder(
                        checkoutId = "chk-fixture-1", placedAtMs = 1_768_651_200_000L,
                        total = Money(12999, "USD"), itemCount = 1, status = "completed",
                        shopDomain = "example.myshopify.com", storeName = "Trail Co.",
                        orderId = "ord-fixture-1",
                        tracking = OrderTracking(
                            orderId = "ord-fixture-1", status = "shipped", currency = "USD",
                            permalinkUrl = "https://example.myshopify.com/orders/ord-fixture-1",
                        ),
                    ),
                ),
                refreshing = false,
                onRefresh = {},
                onOpenUrl = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Loading() {
        DynamicTheme(darkTheme = false) {
            val tabs = listOf(
                RouteTab<Route>(Route.Search, stringResource(R.string.search)) { IconSearch() },
                RouteTab<Route>(Route.Cart, stringResource(R.string.cart)) { IconShoppingCart() },
                RouteTab<Route>(Route.Orders, stringResource(R.string.orders)) { IconReceipt() },
                RouteTab<Route>(Route.Profile, stringResource(R.string.profile_title)) { IconPerson() },
            )
            TabbedPagerScaffold(
                backStack = NavBackStack(arrayOf<Route>(Route.Loading)),
                tabs = tabs,
                loadingRoute = Route.Loading,
            ) {
                ShopLoadingScreen()
            }
        }
    }
}
