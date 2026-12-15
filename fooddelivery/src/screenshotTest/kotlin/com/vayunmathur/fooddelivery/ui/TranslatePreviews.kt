package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.Deal
import com.vayunmathur.fooddelivery.data.DealProgress
import com.vayunmathur.fooddelivery.data.DriverLocation
import com.vayunmathur.fooddelivery.data.MenuCategory
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.MerchantDetail
import com.vayunmathur.fooddelivery.data.MerchantRewards
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.data.OrderAddress
import com.vayunmathur.fooddelivery.data.OrderMerchant
import com.vayunmathur.fooddelivery.data.PlatformSavings
import com.vayunmathur.fooddelivery.data.Referral
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Fixed reference timestamp: 2026-12-01T18:00:00Z. */
private const val FIXED_NOW_MS = 1_796_148_000_000L

/**
 * Translation-only screenshot captures (`group = "translate"`) covering non-store UI states
 * (empty states, error states, checkout states, order tracking states, and account forms)
 * so every UI string has a red-box entry in `metadata_data/photos/fooddelivery/strings.json`.
 */
class TranslatePreviews {

    private val taco = MenuItem(
        id = 1001,
        name = "Carnitas taco",
        description = "Slow-braised pork shoulder, onion, cilantro, corn tortilla",
        price = 495,
        category = "Tacos",
        merchantId = 101,
    )

    private val singleCartItem = listOf(
        CartItem(
            menuItem = taco,
            quantity = 2,
            merchantId = 101,
            merchantName = "Taqueria del Sol",
            lineId = "translate-line-1",
        ),
    )

    private val homeAddress = SavedAddress(
        id = "addr-home",
        label = "Home",
        addressStreet = "742 Valencia St",
        addressCity = "San Francisco",
        addressState = "CA",
        addressZip = "94110",
        aptUnit = "4B",
        gateCode = "#1234",
        isDefault = true,
    )

    private val workAddress = SavedAddress(
        id = "addr-work",
        label = "Work",
        addressStreet = "500 Market St",
        addressCity = "San Francisco",
        addressState = "CA",
        addressZip = "94105",
        isDefault = false,
    )

    private val taqueria = MerchantDetail(
        id = 101,
        name = "Taqueria del Sol",
        addressStreet = "418 Valencia St",
        addressCity = "San Francisco",
        addressState = "CA",
        isOpen = true,
        nextOpenWindow = "Open until 10:00 PM",
        averageRating = 4.8,
        totalRatings = 1_204,
        rewardsPercentage = 5.0,
        merchantTags = listOf("Mexican", "Tacos"),
        categories = listOf(
            MenuCategory(id = 1, name = "Tacos", sortOrder = 0, itemIds = listOf(1001), merchantId = 101),
        ),
        items = listOf(taco),
    )

    private val emptyMenuTaqueria = MerchantDetail(
        id = 101,
        name = "Taqueria del Sol",
        addressStreet = "418 Valencia St",
        addressCity = "San Francisco",
        addressState = "CA",
        isOpen = true,
        averageRating = 4.8,
        totalRatings = 1_204,
        rewardsPercentage = 5.0,
    )

    private val progressDeals = listOf(
        Deal(
            id = 201,
            title = "20% off tacos",
            description = "Unlocked after 3 taco orders",
            merchantId = 101,
            merchantName = "Taqueria del Sol",
            discountPercent = 20.0,
            minOrderCount = 3,
        ),
        Deal(
            id = 202,
            title = "$5 off noodles",
            description = "Order 3 times to unlock",
            merchantId = 102,
            merchantName = "Golden Wok",
            discountAmount = 500,
            minOrderCount = 3,
        ),
    )

    private val inFlightDeliveryOrder = Order(
        id = 9010,
        uuid = "order-9010",
        createdAt = "2026-12-01T17:40:00Z",
        channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
        merchant = OrderMerchant(id = 101, name = "Taqueria del Sol"),
        foodTotal = 1_415,
        deliveryFee = 299,
        taxes = 128,
        orderTotal = 1_842,
        pickedupAt = "2026-12-01T17:52:00Z",
    )

    private val activeTrackingOrder = Order(
        id = 9011,
        uuid = "order-9011",
        createdAt = "2026-12-01T17:40:00Z",
        channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
        merchant = OrderMerchant(id = 101, name = "Taqueria del Sol"),
        foodTotal = 1_415,
        orderTotal = 1_842,
        address = OrderAddress(
            addressStreet = "742 Valencia St",
            addressCity = "San Francisco",
            addressState = "CA",
            addressZip = "94110",
            latitude = 37.7649,
            longitude = -122.4194,
        ),
        driverLocations = listOf(
            DriverLocation(latitude = 37.7520, longitude = -122.4194, createdAt = "2026-12-01T17:59:00Z"),
        ),
        courierName = "Alex",
        courierPhone = "555-0199",
        liveDeliveryEta = "2026-12-01T18:15:00Z",
        deliveryTrackingUrl = "https://example.com/track/9011",
    )

    private val arrivingTrackingOrder = Order(
        id = 9012,
        uuid = "order-9012",
        createdAt = "2026-12-01T17:40:00Z",
        channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
        merchant = OrderMerchant(id = 101, name = "Taqueria del Sol"),
        foodTotal = 1_415,
        orderTotal = 1_842,
        courierName = "Alex",
        liveDeliveryEta = "2026-12-01T18:00:00Z",
        driverReachedCustomerAt = "2026-12-01T17:59:30Z",
    )

    private val minimalCustomer = Customer(
        id = 42,
        firstName = "Sam",
        lastName = "Rivera",
    )

    @PreviewTest
    @Preview(name = "90-checkout-success", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90CheckoutSuccess() {
        DynamicTheme(darkTheme = true) {
            CheckoutSuccess()
        }
    }

    @PreviewTest
    @Preview(name = "91-checkout-address", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91CheckoutAddress() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.checkout)) { padding ->
                CheckoutOrderContent(
                    items = singleCartItem,
                    isPickup = false,
                    onPickupChange = {},
                    addresses = listOf(homeAddress),
                    addressesLoaded = true,
                    selectedAddress = homeAddress,
                    onAddressSelect = {},
                    deliveryInstructions = "",
                    onInstructionsChange = {},
                    tipCents = 300,
                    onTipChange = {},
                    deals = emptyList(),
                    selectedDealId = null,
                    onDealSelect = {},
                    promoCode = "",
                    onPromoChange = {},
                    subtotal = 9.90,
                    fetchingPrices = false,
                    taxesDollars = 0.89,
                    deliveryFeeDollars = 2.99,
                    feesDollars = 0.0,
                    tipsDollars = 3.00,
                    rewardsApplied = 0.0,
                    payTotal = 16.78,
                    displayTotal = 16.78,
                    error = null,
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-checkout-pricing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92CheckoutPricing() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.checkout)) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    CheckoutOrderContent(
                        items = singleCartItem,
                        isPickup = true,
                        onPickupChange = {},
                        addresses = emptyList(),
                        addressesLoaded = true,
                        selectedAddress = null,
                        onAddressSelect = {},
                        deliveryInstructions = "",
                        onInstructionsChange = {},
                        tipCents = 200,
                        onTipChange = {},
                        deals = emptyList(),
                        selectedDealId = null,
                        onDealSelect = {},
                        promoCode = "",
                        onPromoChange = {},
                        subtotal = 9.90,
                        fetchingPrices = true,
                        taxesDollars = null,
                        deliveryFeeDollars = null,
                        feesDollars = null,
                        tipsDollars = null,
                        rewardsApplied = 0.0,
                        payTotal = null,
                        displayTotal = null,
                        error = null,
                        modifier = Modifier.weight(1f),
                    )
                    CheckoutPlaceOrderCard(
                        checkoutResponse = null,
                        merchantId = 101,
                        isPickup = true,
                        tipCents = 200,
                        promoCode = "",
                        selectedDealId = null,
                        selectedAddress = null,
                        deliveryInstructions = "",
                        merchantName = "Taqueria del Sol",
                        paying = false,
                        fetchingPrices = true,
                        payTotal = null,
                        onPayingChange = {},
                        paymentSheet = null,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-home-no-address", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93HomeNoAddress() {
        DynamicTheme(darkTheme = true) {
            HomeContent(merchants = emptyList(), noAddress = true)
        }
    }

    @PreviewTest
    @Preview(name = "94-home-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94HomeEmpty() {
        DynamicTheme(darkTheme = true) {
            HomeContent(merchants = emptyList(), noAddress = false)
        }
    }

    @PreviewTest
    @Preview(name = "95-deals-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95DealsEmpty() {
        DynamicTheme(darkTheme = true) {
            DealsContent(deals = emptyList(), progress = emptyMap(), loading = false)
        }
    }

    @PreviewTest
    @Preview(name = "96-deals-progress", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96DealsProgress() {
        DynamicTheme(darkTheme = true) {
            DealsContent(
                deals = progressDeals,
                progress = mapOf(
                    201 to DealProgress(ordersCount = 3, isComplete = true),
                    202 to DealProgress(ordersCount = 1, isComplete = false),
                ),
                loading = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-restaurant-empty-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97RestaurantEmptyMenu() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(
                merchant = emptyMenuTaqueria,
                rewards = MerchantRewards(merchantId = 101, balance = 750),
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-restaurant-search-no-match", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98RestaurantSearchNoMatch() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(
                merchant = taqueria,
                initialQuery = "sushi",
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-restaurant-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99RestaurantNotFound() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(merchant = null, loading = false)
        }
    }

    @PreviewTest
    @Preview(name = "900-cart-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview900CartEmpty() {
        DynamicTheme(darkTheme = true) {
            CartScreen(items = emptyList(), onRemoveItem = {}, onCheckout = {})
        }
    }

    @PreviewTest
    @Preview(name = "901-orders-signed-out", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview901OrdersSignedOut() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(orders = emptyList(), loading = false, isLoggedIn = false)
        }
    }

    @PreviewTest
    @Preview(name = "902-orders-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview902OrdersEmpty() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(orders = emptyList(), loading = false, isLoggedIn = true)
        }
    }

    @PreviewTest
    @Preview(name = "903-orders-active-delivery", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview903OrdersActiveDelivery() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(orders = listOf(inFlightDeliveryOrder), loading = false, isLoggedIn = true)
        }
    }

    @PreviewTest
    @Preview(name = "904-order-tracking-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview904OrderTrackingNotFound() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(order = null, loading = false, orderId = 9010)
        }
    }

    @PreviewTest
    @Preview(name = "905-order-tracking-active", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview905OrderTrackingActive() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(
                order = activeTrackingOrder,
                loading = false,
                orderId = 9011,
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "906-order-tracking-arriving", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview906OrderTrackingArriving() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(
                order = arrivingTrackingOrder,
                loading = false,
                orderId = 9012,
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "907-email-verification-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview907EmailVerificationError() {
        DynamicTheme(darkTheme = true) {
            EmailVerificationContent(state = VerifyState.ERROR, onRetry = {}, onDone = {})
        }
    }

    @PreviewTest
    @Preview(name = "908-account-sign-in", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview908AccountSignIn() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                customer = null,
                savings = null,
                referrals = emptyList(),
                platformSavings = null,
                notice = null,
                loggedIn = false,
                authResolved = true,
                phone = "555-0142",
                code = "",
                codeSent = true,
                authLoading = false,
                addresses = listOf(homeAddress, workAddress),
                addressesLoaded = true,
                addressForm = AddressFormState(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "909-account-referrals", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview909AccountReferrals() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                customer = minimalCustomer,
                savings = null,
                referrals = listOf(Referral(id = 1, code = "SAM-INVITE", status = "Completed")),
                platformSavings = PlatformSavings(totalCustomerSavings = 4_820_000),
                notice = null,
                loggedIn = true,
                authResolved = true,
                phone = "",
                code = "",
                codeSent = false,
                authLoading = false,
                addresses = emptyList(),
                addressesLoaded = true,
                addressForm = AddressFormState(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "910-account-address-form", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910AccountAddressForm() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                customer = null,
                savings = null,
                referrals = emptyList(),
                platformSavings = null,
                notice = null,
                loggedIn = false,
                authResolved = false,
                phone = "",
                code = "",
                codeSent = false,
                authLoading = false,
                addresses = emptyList(),
                addressesLoaded = true,
                addressForm = AddressFormState(showing = true),
            )
        }
    }
}
