package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.ManualShipment
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.OrderShipment
import com.vayunmathur.shop.data.OrderTracking
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.data.ProductImage
import com.vayunmathur.shop.data.ProductVariant
import com.vayunmathur.shop.data.ShopProfile
import com.vayunmathur.shop.data.UcpProduct
import com.vayunmathur.shop.domain.ManualShipmentStatus
import com.vayunmathur.shop.domain.ShipmentCarrier
import com.vayunmathur.shop.ui.dialogs.TrackShipmentDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val TABLET = "spec:width=900dp,height=640dp,dpi=320"
private const val FIXED_ORDER_TIME_MS = 1_768_651_200_000L

/**
 * Non-store translation-context previews (`group = "translate"`) covering empty,
 * error, filter, multi-store, wide-layout, tracking-status, and snackbar states
 * so `metadata_data/photos/shop/strings.json` records exact red-box locations for
 * every UI string in `shop/src/main/res/values/strings.xml`.
 */
class TranslatePreviews {

    private val sampleProfile = ShopProfile(
        firstName = "Ada",
        lastName = "Lovelace",
        email = "ada@example.com",
        phone = "+14155550123",
        city = "London",
        country = "GB",
    )

    private val trailVariant = ProductVariant(
        id = "v-trail-9",
        title = "9 / Blue",
        price = Money(12999, "USD"),
        available = true,
        storeName = "Trail Co.",
        shopDomain = "trail.example",
    )

    private val baseProduct = UcpProduct(
        id = "prod-trail-runner",
        title = "Trail Runner",
        description = "Lightweight shoes for everyday trails.",
        priceRange = Money(12999, "USD"),
        url = "https://trail.example/products/trail-runner",
        platformId = "shopify",
        shopDomain = "trail.example",
        storeName = "Trail Co.",
        checkoutEligible = true,
        variants = listOf(trailVariant),
    )

    private val singleStoreCart = listOf(
        CartLine(
            variantId = "v-trail-9",
            productTitle = "Trail Runner",
            variantTitle = "9 / Blue",
            unitPrice = Money(12999, "USD"),
            platformId = "shopify",
            shopDomain = "trail.example",
            storeName = "Trail Co.",
            quantity = 1,
        ),
    )

    private val multiStoreCart = listOf(
        CartLine(
            variantId = "v-unknown-1",
            productTitle = "Camp Mug",
            variantTitle = "12 oz",
            unitPrice = Money(2400, "USD"),
            platformId = "generic",
            shopDomain = "",
            storeName = "",
            quantity = 1,
        ),
        CartLine(
            variantId = "v-trail-9",
            productTitle = "Trail Runner",
            variantTitle = "9 / Blue",
            unitPrice = Money(12999, "USD"),
            platformId = "shopify",
            shopDomain = "trail.example",
            storeName = "Trail Co.",
            quantity = 2,
        ),
    )

    private fun trackedOrder(
        id: String,
        store: String,
        status: String,
        amount: Long,
        itemCount: Int = 1,
    ): PlacedOrder = PlacedOrder(
        checkoutId = "chk-$id",
        placedAtMs = FIXED_ORDER_TIME_MS,
        total = Money(amount, "USD"),
        itemCount = itemCount,
        status = "completed",
        shopDomain = "trail.example",
        storeName = store,
        orderId = "ord-$id",
        tracking = OrderTracking(
            orderId = "ord-$id",
            status = status,
            currency = "USD",
        ),
    )

    @PreviewTest
    @Preview(name = "90-search-initial-prompt", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview900SearchInitialPrompt() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                SearchContent(
                    query = "",
                    onQueryChange = {},
                    searching = false,
                    results = emptyList(),
                    onSearch = {},
                    onProductClick = { _, _, _ -> },
                    scopeName = "Trail Co.",
                    onClearScope = {},
                    linkPrompt = LinkPrompt(onOpenSettings = {}, onDismiss = {}),
                    modifier = Modifier.fillMaxSize(),
                )
                PreviewSnackbar(
                    message = stringResource(R.string.settings_no_app),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-search-no-results", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview901SearchNoResults() {
        DynamicTheme(darkTheme = true) {
            SearchContent(
                query = "trail socks",
                onQueryChange = {},
                searching = false,
                results = emptyList(),
                onSearch = {},
                onProductClick = { _, _, _ -> },
                searchedQuery = "trail socks",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-search-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview902SearchFailed() {
        DynamicTheme(darkTheme = true) {
            SearchContent(
                query = "trail shoes",
                onQueryChange = {},
                searching = false,
                results = emptyList(),
                onSearch = {},
                onProductClick = { _, _, _ -> },
                searchError = "Couldn't reach the store. Try again.",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-cart-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview903CartEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.cart),
                snackbarHost = { PreviewSnackbar(stringResource(R.string.payment_link_missing)) },
            ) { padding ->
                CartContent(
                    cart = emptyList(),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-cart-multistore", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview904CartMultiStore() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.cart),
                snackbarHost = { PreviewSnackbar(stringResource(R.string.payment_page_no_app)) },
            ) { padding ->
                CartContent(
                    cart = multiStoreCart,
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-cart-summary-wide", device = TABLET, group = "translate", showSystemUi = true)
    @Composable
    fun Preview905CartSummaryWide() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.cart)) { padding ->
                CartContent(
                    cart = singleStoreCart,
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-orders-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview906OrdersEmpty() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                OrdersContent(
                    orders = emptyList(),
                    refreshing = false,
                    onRefresh = {},
                    onOpenUrl = {},
                )
                PreviewSnackbar(
                    message = stringResource(R.string.order_deleted),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-orders-pending-refund", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview907OrdersPendingRefund() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(
                orders = listOf(
                    PlacedOrder(
                        checkoutId = "chk-pending-1",
                        placedAtMs = FIXED_ORDER_TIME_MS,
                        total = Money(4800, "USD"),
                        itemCount = 2,
                        continueUrl = "https://trail.example/checkouts/1",
                        status = "pending",
                        shopDomain = "trail.example",
                        storeName = "Trail Co.",
                    ),
                    PlacedOrder(
                        checkoutId = "chk-placed-2",
                        placedAtMs = FIXED_ORDER_TIME_MS,
                        total = Money(8900, "USD"),
                        itemCount = 1,
                        status = "completed",
                        shopDomain = "ridge.example",
                        storeName = "Ridge Gear",
                    ),
                    PlacedOrder(
                        checkoutId = "chk-refund-3",
                        placedAtMs = FIXED_ORDER_TIME_MS,
                        total = Money(12999, "USD"),
                        itemCount = 1,
                        status = "completed",
                        shopDomain = "trail.example",
                        storeName = "Trail Co.",
                        orderId = "ord-refund-3",
                        tracking = OrderTracking(
                            orderId = "ord-refund-3",
                            status = "confirmed",
                            currency = "USD",
                            refundedTotal = 2500,
                            shipments = listOf(
                                OrderShipment(
                                    trackingNumber = "1Z999AA101",
                                    trackingUrl = "https://track.example/1Z999AA101",
                                    carrier = "UPS",
                                    status = "shipped",
                                    occurredAt = "2026-11-10T14:30:00Z",
                                ),
                            ),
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
    @Preview(name = "98-orders-tracking-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview908OrdersTrackingA() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                OrdersContent(
                    orders = listOf(
                        trackedOrder("in-transit", "Trail Co.", "in_transit", 12999, itemCount = 2),
                        trackedOrder("out", "Ridge Gear", "out_for_delivery", 6400, itemCount = 1),
                        trackedOrder("partial", "Summit Supply", "partially_delivered", 18500, itemCount = 3),
                    ),
                    refreshing = false,
                    onRefresh = {},
                    onOpenUrl = {},
                )
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = pluralStringResource(R.plurals.order_items, 2, 2),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-orders-tracking-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview909OrdersTrackingB() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(
                orders = listOf(
                    trackedOrder("delivered", "Trail Co.", "delivered", 12999, itemCount = 1),
                    trackedOrder("issue", "Ridge Gear", "delivery_issue", 6400, itemCount = 2),
                    trackedOrder("canceled", "Summit Supply", "canceled", 4200, itemCount = 1),
                ),
                refreshing = false,
                onRefresh = {},
                onOpenUrl = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "910-product-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910ProductUnavailable() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.app_name),
                onNavigateBack = {},
            ) { padding ->
                ErrorState(
                    title = stringResource(R.string.product_unavailable),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    retryLabel = stringResource(R.string.retry),
                    onRetry = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "911-product-checking-gallery", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911ProductCheckingGallery() {
        val galleryProduct = baseProduct.copy(
            description = "",
            images = listOf(
                ProductImage(url = "file:///fixture-product-1.png"),
                ProductImage(url = "file:///fixture-product-2.png"),
            ),
        )
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = galleryProduct.title,
                onNavigateBack = {},
                scrollBehavior = appBarScrollBehavior(),
            ) { padding ->
                ProductDetailContent(
                    product = galleryProduct,
                    selectedVariantId = "",
                    quantity = 1,
                    loading = true,
                    verified = false,
                    failure = null,
                    onSelectVariant = {},
                    onQuantityChange = {},
                    onRetry = {},
                    onAddToCart = {},
                    onBuyNow = {},
                    onOpenUrl = {},
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "912-product-out-of-stock", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912ProductOutOfStock() {
        val oosProduct = baseProduct.copy(
            checkoutEligible = false,
            variants = listOf(
                ProductVariant(
                    id = "v-default",
                    title = "",
                    price = Money(12999, "USD"),
                    available = true,
                    storeName = "Trail Co.",
                    shopDomain = "trail.example",
                ),
                ProductVariant(
                    id = "v-oos",
                    title = "10 / Green",
                    price = Money(13999, "USD"),
                    available = false,
                    storeName = "Trail Co.",
                    shopDomain = "trail.example",
                ),
            ),
        )
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = oosProduct.title,
                onNavigateBack = {},
                snackbarHost = { PreviewSnackbar(stringResource(R.string.added_to_cart)) },
            ) { padding ->
                ProductDetailContent(
                    product = oosProduct,
                    selectedVariantId = "v-oos",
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
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "913-product-unverified", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913ProductUnverified() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = baseProduct.title, onNavigateBack = {}) { padding ->
                ProductDetailContent(
                    product = baseProduct,
                    selectedVariantId = trailVariant.id,
                    quantity = 1,
                    loading = false,
                    verified = false,
                    failure = null,
                    onSelectVariant = {},
                    onQuantityChange = {},
                    onRetry = {},
                    onAddToCart = {},
                    onBuyNow = {},
                    onOpenUrl = {},
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "914-product-domain-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914ProductDomainMissing() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = baseProduct.title, onNavigateBack = {}) { padding ->
                ProductDetailContent(
                    product = baseProduct,
                    selectedVariantId = trailVariant.id,
                    quantity = 1,
                    loading = false,
                    verified = false,
                    failure = stringResource(R.string.product_domain_missing),
                    onSelectVariant = {},
                    onQuantityChange = {},
                    onRetry = {},
                    onAddToCart = {},
                    onBuyNow = {},
                    onOpenUrl = {},
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "915-product-variant-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915ProductVariantMissing() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = baseProduct.title, onNavigateBack = {}) { padding ->
                ProductDetailContent(
                    product = baseProduct,
                    selectedVariantId = trailVariant.id,
                    quantity = 1,
                    loading = false,
                    verified = false,
                    failure = stringResource(R.string.product_variant_missing),
                    onSelectVariant = {},
                    onQuantityChange = {},
                    onRetry = {},
                    onAddToCart = {},
                    onBuyNow = {},
                    onOpenUrl = {},
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "916-product-refresh-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview916ProductRefreshFailed() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = baseProduct.title, onNavigateBack = {}) { padding ->
                ProductDetailContent(
                    product = baseProduct,
                    selectedVariantId = trailVariant.id,
                    quantity = 1,
                    loading = false,
                    verified = false,
                    failure = stringResource(R.string.product_refresh_failed),
                    onSelectVariant = {},
                    onQuantityChange = {},
                    onRetry = {},
                    onAddToCart = {},
                    onBuyNow = {},
                    onOpenUrl = {},
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "917-checkout-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview917CheckoutFailed() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = "Trail Co.",
                onClose = {},
                snackbarHost = {
                    PreviewSnackbar(stringResource(R.string.order_placed_with_store, "Trail Co."))
                },
            ) { padding ->
                ErrorState(
                    title = stringResource(R.string.checkout_load_failed),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    retryLabel = stringResource(R.string.open_in_browser),
                    onRetry = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "918-profile-saved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview918ProfileSaved() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ProfileContent(profile = sampleProfile, required = false, onSave = {})
                PreviewSnackbar(
                    message = stringResource(R.string.profile_saved),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "919-profile-save-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview919ProfileSaveFailed() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ProfileContent(profile = sampleProfile, required = false, onSave = {})
                PreviewSnackbar(
                    message = stringResource(R.string.profile_save_failed),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "920-track-shipment-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview920TrackShipmentDialog() {
        DynamicTheme(darkTheme = true) {
            TrackShipmentDialog(
                existing = null,
                onSave = {},
                onDismiss = {},
                initialDraft =
                    ManualShipment(
                        title = "Mechanical Keyboard",
                        sender = "KeyCo",
                        trackingNumber = "1Z999AA10123456784",
                        carrierId = ShipmentCarrier.UPS.id,
                        status = ManualShipmentStatus.PENDING.wireValue,
                        notes = "Leave by front porch",
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "921-track-shipment-dialog-edit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview921TrackShipmentDialogEdit() {
        DynamicTheme(darkTheme = true) {
            TrackShipmentDialog(
                existing =
                    PlacedOrder(
                        checkoutId = "manual-edit-1",
                        placedAtMs = FIXED_ORDER_TIME_MS,
                        status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                        platformId = "manual",
                        manualShipment =
                            ManualShipment(
                                title = "Framed Poster",
                                sender = "Print Lab",
                                trackingNumber = "CUSTOM-42",
                                carrierId = ShipmentCarrier.OTHER.id,
                                status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                                customTrackingUrl = "http://invalid.example",
                            ),
                    ),
                onSave = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "922-orders-manual-shipments", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922OrdersManualShipments() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                OrdersContent(
                    orders =
                        listOf(
                            PlacedOrder(
                                checkoutId = "manual-ups-1",
                                placedAtMs = FIXED_ORDER_TIME_MS,
                                status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                                platformId = "manual",
                                storeName = "KeyCo",
                                manualShipment =
                                    ManualShipment(
                                        title = "Mechanical Keyboard",
                                        sender = "KeyCo",
                                        trackingNumber = "1Z999AA10123456784",
                                        carrierId = ShipmentCarrier.UPS.id,
                                        status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                                        notes = "Signature not required",
                                    ),
                            ),
                            PlacedOrder(
                                checkoutId = "manual-other-2",
                                placedAtMs = FIXED_ORDER_TIME_MS,
                                status = ManualShipmentStatus.PENDING.wireValue,
                                platformId = "manual",
                                manualShipment =
                                    ManualShipment(
                                        title = "Custom Desk Mat",
                                        trackingNumber = "CUSTOM-42",
                                        carrierId = ShipmentCarrier.OTHER.id,
                                        status = ManualShipmentStatus.PENDING.wireValue,
                                        customTrackingUrl = "https://track.example.com/CUSTOM-42",
                                    ),
                            ),
                        ),
                    refreshing = false,
                    onRefresh = {},
                    onOpenUrl = {},
                )
                PreviewSnackbar(
                    message = stringResource(R.string.tracking_copied),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "923-orders-manual-saved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview923OrdersManualSaved() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                OrdersContent(
                    orders =
                        listOf(
                            PlacedOrder(
                                checkoutId = "manual-delivered-1",
                                placedAtMs = FIXED_ORDER_TIME_MS,
                                status = ManualShipmentStatus.DELIVERED.wireValue,
                                platformId = "manual",
                                manualShipment =
                                    ManualShipment(
                                        title = "Hiking Socks",
                                        trackingNumber = "9400111899223333444455",
                                        carrierId = ShipmentCarrier.USPS.id,
                                        status = ManualShipmentStatus.DELIVERED.wireValue,
                                    ),
                            ),
                        ),
                    refreshing = false,
                    onRefresh = {},
                    onOpenUrl = {},
                )
                PreviewSnackbar(
                    message = stringResource(R.string.shipment_saved),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "924-orders-manual-delivered", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview924OrdersManualDelivered() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                OrdersContent(
                    orders = emptyList(),
                    refreshing = false,
                    onRefresh = {},
                    onOpenUrl = {},
                )
                PreviewSnackbar(
                    message = stringResource(R.string.shipment_marked_delivered),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "925-orders-manual-deleted", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview925OrdersManualDeleted() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                OrdersContent(
                    orders = emptyList(),
                    refreshing = false,
                    onRefresh = {},
                    onOpenUrl = {},
                )
                PreviewSnackbar(
                    message = stringResource(R.string.shipment_deleted),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun PreviewSnackbar(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}
