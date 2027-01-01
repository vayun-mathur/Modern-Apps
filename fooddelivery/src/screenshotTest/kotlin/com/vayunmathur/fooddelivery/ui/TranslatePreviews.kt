package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.FulfillmentMode
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.FoodCheckoutLineItem
import com.vayunmathur.fooddelivery.network.FoodCheckoutSession
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodEstablishmentMenuResponse
import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.fooddelivery.network.FoodMenuCategory
import com.vayunmathur.fooddelivery.network.FoodTotalLine
import com.vayunmathur.fooddelivery.ui.dialogs.ModifierDialog
import com.vayunmathur.fooddelivery.ui.dialogs.PendingCartDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val WIDE = "spec:width=1280dp,height=800dp,dpi=240"

/** Fixed reference timestamp: 2026-12-01T18:00:00Z. */
private const val FIXED_NOW_MS = 1_796_148_000_000L

/**
 * Translation-only screenshot captures (`group = "translate"`) covering empty, error,
 * checkout-ready, tracking, and form states so every translatable UI string in
 * `values/strings.xml` receives a red-box entry in `metadata_data/photos/fooddelivery/strings.json`.
 */
class TranslatePreviews {
    private val taco =
        FoodDish(
            id = "carnitas-taco",
            title = "Carnitas taco",
            description = "Slow-braised pork shoulder, onion, cilantro, corn tortilla",
            priceCents = 495L,
        )

    private val singleCartItem =
        listOf(
            CartItem(
                dish = taco,
                quantity = 2,
                establishmentId = "taqueria-del-sol",
                establishmentName = "Taqueria del Sol",
                lineId = "translate-line-1",
            ),
        )

    private val unnamedAddress =
        SavedAddress(
            id = "addr-unnamed",
            label = "",
            addressStreet = "742 Valencia St",
            addressCity = "San Francisco",
            addressState = "CA",
            addressZip = "94110",
            aptUnit = "4B",
            gateCode = "#1234",
            isDefault = true,
        )

    private val taqueriaSummary =
        FoodEstablishmentSummary(
            id = "taqueria-del-sol",
            provider = "ucp",
            name = "Taqueria del Sol",
            cuisine = "Mexican",
            address = "418 Valencia St, San Francisco, CA",
            rating = 4.8,
            reviewCount = 1_204L,
        )

    private val taqueriaMenu =
        FoodEstablishmentMenuResponse(
            establishment = taqueriaSummary,
            categories = listOf(FoodMenuCategory(id = "tacos", title = "Tacos", dishes = listOf(taco))),
        )

    private val emptyMenu = FoodEstablishmentMenuResponse(establishment = taqueriaSummary)

    private val readySession =
        FoodCheckoutSession(
            sessionId = "sess-ready",
            status = "requires_escalation",
            establishmentId = "taqueria-del-sol",
            establishmentName = "Taqueria del Sol",
            fulfillmentMode = "delivery",
            continueUrl = "https://checkout.example.com/sess-ready",
            lineItems =
                listOf(
                    FoodCheckoutLineItem(
                        dishId = "carnitas-taco",
                        title = "Carnitas taco",
                        quantity = 2,
                        unitPriceCents = 495L,
                        totalCents = 990L,
                    ),
                ),
            totals =
                listOf(
                    FoodTotalLine(type = "subtotal", displayText = "Subtotal", amountCents = 990L),
                    FoodTotalLine(type = "tax", displayText = "Tax", amountCents = 89L),
                    FoodTotalLine(type = "total", displayText = "", amountCents = 1_079L),
                ),
        )

    @PreviewTest
    @Preview(name = "90-home-no-address", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90HomeNoAddress() {
        DynamicTheme(darkTheme = true) {
            HomeContent(establishments = emptyList(), noAddress = true)
        }
    }

    @PreviewTest
    @Preview(name = "91-home-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91HomeEmpty() {
        DynamicTheme(darkTheme = true) {
            HomeContent(establishments = emptyList(), locationDisplay = "San Francisco, CA")
        }
    }

    @PreviewTest
    @Preview(name = "92-home-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92HomeError() {
        DynamicTheme(darkTheme = true) {
            HomeContent(
                establishments = emptyList(),
                locationDisplay = "San Francisco, CA",
                errorMessage = "Couldn't reach the food service.",
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-restaurant-empty-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93RestaurantEmptyMenu() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(menu = emptyMenu)
        }
    }

    @PreviewTest
    @Preview(name = "94-restaurant-search-no-match", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94RestaurantSearchNoMatch() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(menu = taqueriaMenu, initialQuery = "sushi")
        }
    }

    @PreviewTest
    @Preview(name = "95-restaurant-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95RestaurantNotFound() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(menu = null, loading = false)
        }
    }

    @PreviewTest
    @Preview(name = "96-cart-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96CartEmpty() {
        DynamicTheme(darkTheme = true) {
            CartScreen(items = emptyList(), onRemoveItem = {}, onCheckout = {})
        }
    }

    @PreviewTest
    @Preview(name = "97-checkout-preparing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97CheckoutPreparing() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.checkout)) { padding ->
                CheckoutBody(
                    items = singleCartItem,
                    fulfillmentMode = FulfillmentMode.DELIVERY,
                    onFulfillmentChange = {},
                    scheduledAt = "",
                    onScheduledAtChange = {},
                    addresses = emptyList(),
                    addressesLoaded = true,
                    selectedAddress = null,
                    onAddressSelect = {},
                    session = null,
                    submitting = true,
                    errorMessage = null,
                    onCreateCheckout = {},
                    onContinueCheckout = {},
                    onViewOrders = {},
                    contentPadding = padding,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-checkout-ready", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98CheckoutReady() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.checkout)) { padding ->
                CheckoutBody(
                    items = singleCartItem,
                    fulfillmentMode = FulfillmentMode.DELIVERY,
                    onFulfillmentChange = {},
                    scheduledAt = "",
                    onScheduledAtChange = {},
                    addresses = listOf(unnamedAddress),
                    addressesLoaded = true,
                    selectedAddress = unnamedAddress,
                    onAddressSelect = {},
                    session = readySession,
                    submitting = false,
                    errorMessage = null,
                    onCreateCheckout = {},
                    onContinueCheckout = {},
                    onViewOrders = {},
                    contentPadding = padding,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-orders-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99OrdersEmpty() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(orders = emptyList(), loading = false)
        }
    }

    @PreviewTest
    @Preview(name = "900-order-tracking-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview900OrderTrackingNotFound() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(order = null, loading = false, sessionId = "sess-missing")
        }
    }

    @PreviewTest
    @Preview(name = "901-order-tracking-eta-minutes", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview901OrderTrackingEtaMinutes() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(
                order =
                    FoodOrderRecord(
                        sessionId = "sess-iso",
                        establishmentName = "Taqueria del Sol",
                        status = "preparing",
                        eta = "2026-12-01T18:18:00Z",
                    ),
                loading = false,
                sessionId = "sess-iso",
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "902-order-tracking-arriving", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview902OrderTrackingArriving() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(
                order =
                    FoodOrderRecord(
                        sessionId = "sess-now",
                        establishmentName = "Taqueria del Sol",
                        status = "arriving",
                        eta = "2026-12-01T18:00:00Z",
                        continueUrl = "https://checkout.example.com/sess-now",
                    ),
                loading = false,
                sessionId = "sess-now",
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "903-account-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview903AccountEmpty() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                addresses = emptyList(),
                addressesLoaded = true,
                addressForm = AddressFormState(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "904-account-add-form", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview904AccountAddForm() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                addresses = emptyList(),
                addressesLoaded = true,
                addressForm = AddressFormState(showing = true, triedSubmit = true),
            )
        }
    }

    @PreviewTest
    @Preview(name = "905-account-edit-form", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview905AccountEditForm() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                addresses = listOf(unnamedAddress),
                addressesLoaded = true,
                addressForm = AddressFormState(editing = unnamedAddress, showing = true),
            )
        }
    }

    @PreviewTest
    @Preview(name = "906-modifier-loading-edit", device = PHONE, group = "translate")
    @Composable
    fun Preview906ModifierLoadingEdit() {
        DynamicTheme(darkTheme = true) {
            ModifierDialog(
                dish = taco,
                loadingModifiers = true,
                confirmLabel = stringResource(R.string.save_changes),
                onDismiss = {},
                onConfirm = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "907-pending-cart-fallback", device = PHONE, group = "translate")
    @Composable
    fun Preview907PendingCartFallback() {
        DynamicTheme(darkTheme = true) {
            PendingCartDialog(
                currentName = "",
                newName = "",
                onDismiss = {},
                onConfirm = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "908-discover-all-filters", device = WIDE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview908DiscoverAllFilters() {
        DynamicTheme(darkTheme = true) {
            HomeContent(establishments = emptyList(), locationDisplay = "San Francisco, CA")
        }
    }
}
