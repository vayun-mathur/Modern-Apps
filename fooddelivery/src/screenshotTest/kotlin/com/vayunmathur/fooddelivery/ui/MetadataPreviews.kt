package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.CustomerSavings
import com.vayunmathur.fooddelivery.data.Deal
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.data.OrderMerchant
import com.vayunmathur.fooddelivery.ui.dialogs.DeleteAccountDialog
import com.vayunmathur.fooddelivery.ui.dialogs.EditProfileDialog
import com.vayunmathur.fooddelivery.ui.dialogs.ModifierDialog
import com.vayunmathur.fooddelivery.ui.dialogs.OrderFeedbackDialog
import com.vayunmathur.fooddelivery.ui.dialogs.PendingCartDialog
import com.vayunmathur.fooddelivery.data.MenuCategory
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.Merchant
import com.vayunmathur.fooddelivery.data.MerchantDetail
import com.vayunmathur.fooddelivery.data.Modifier as DataModifier
import com.vayunmathur.fooddelivery.data.ModifierGroup
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.NavBackStack

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store listing images for `:fooddelivery`. See `common-conventions-preview-metadata`.
 *
 * The screens fetched from the Bites API inside a `LaunchedEffect`, so [HomeContent] and
 * [RestaurantContent] were split out of them; [CartScreen] was already stateless.
 *
 * Every image URL below is deliberately empty. `AsyncImage` needs a real `Context` for its
 * `ImageLoader` and a network round-trip that a static preview never waits for, so a URL here
 * would buy an empty box at best and a Layoutlib failure at worst — the card layouts already
 * degrade to text-only when there is no image.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…).
 */
class MetadataPreviews {

    /** Prices are in cents, the way the API reports them. */
    private val merchants = listOf(
        Merchant(
            id = 101,
            name = "Taqueria del Sol",
            addressStreet = "418 Valencia St",
            addressCity = "San Francisco",
            addressState = "CA",
            isOpen = true,
            averageRating = 4.8,
            totalRatings = 1_204,
            rewardsPercentage = 5.0,
            merchantTags = listOf("Mexican", "Tacos", "Burritos"),
            freeDeliveryThreshold = 2_500,
            doordashMarkup = 1_150,
            doordashMarkupComparison = 1_580,
            distance = 0.4,
        ),
        Merchant(
            id = 102,
            name = "Golden Wok",
            addressStreet = "77 Clement St",
            addressCity = "San Francisco",
            addressState = "CA",
            isOpen = true,
            averageRating = 4.5,
            totalRatings = 862,
            merchantTags = listOf("Chinese", "Noodles"),
            distance = 1.2,
        ),
        Merchant(
            id = 103,
            name = "Marina Poke",
            addressStreet = "2201 Chestnut St",
            addressCity = "San Francisco",
            addressState = "CA",
            isOpen = false,
            closingTime = "Closed · opens 11:00 AM",
            averageRating = 4.6,
            totalRatings = 431,
            merchantTags = listOf("Hawaiian", "Healthy"),
            distance = 2.1,
        ),
        Merchant(
            id = 104,
            name = "Sunset Slice",
            addressStreet = "1300 Irving St",
            addressCity = "San Francisco",
            addressState = "CA",
            isOpen = true,
            nextOpenWindow = "Open until 11:00 PM",
            averageRating = 4.3,
            totalRatings = 2_017,
            rewardsPercentage = 3.0,
            merchantTags = listOf("Pizza", "Late night"),
            distance = 3.4,
        ),
    )

    private val salsaChoice = ModifierGroup(
        id = 1,
        name = "Salsa",
        required = true,
        minSelections = 1,
        maxSelections = 1,
        modifiers = listOf(
            DataModifier(id = 11, name = "Salsa verde"),
            DataModifier(id = 12, name = "Salsa roja"),
            DataModifier(id = 13, name = "Habanero", price = 50),
        ),
    )

    private val extras = ModifierGroup(
        id = 2,
        name = "Add extras",
        maxSelections = 3,
        modifiers = listOf(
            DataModifier(id = 21, name = "Guacamole", price = 225),
            DataModifier(id = 22, name = "Queso fresco", price = 150),
            DataModifier(id = 23, name = "Extra tortilla", price = 75),
        ),
    )

    private val carnitasTaco = MenuItem(
        id = 1001,
        name = "Carnitas taco",
        description = "Slow-braised pork shoulder, onion, cilantro, corn tortilla",
        price = 495,
        category = "Tacos",
        merchantId = 101,
        doordashPrice = 675,
        modifierGroups = listOf(salsaChoice, extras),
    )

    private val menuItems = listOf(
        carnitasTaco,
        MenuItem(
            id = 1002,
            name = "Al pastor taco",
            description = "Adobada pork off the trompo, grilled pineapple",
            price = 495,
            category = "Tacos",
            merchantId = 101,
            doordashPrice = 675,
            modifierGroups = listOf(salsaChoice),
        ),
        MenuItem(
            id = 1003,
            name = "Baja fish taco",
            description = "Beer-battered cod, cabbage slaw, chipotle crema",
            price = 550,
            category = "Tacos",
            merchantId = 101,
        ),
        MenuItem(
            id = 1004,
            name = "Carne asada burrito",
            description = "Grilled steak, rice, black beans, pico de gallo, jack cheese",
            price = 1_295,
            category = "Burritos",
            merchantId = 101,
            doordashPrice = 1_580,
            modifierGroups = listOf(extras),
        ),
        MenuItem(
            id = 1005,
            name = "Veggie burrito",
            description = "Grilled peppers, rice, pinto beans, guacamole",
            price = 1_095,
            category = "Burritos",
            merchantId = 101,
        ),
        MenuItem(
            id = 1006,
            name = "Horchata",
            description = "House-made, cinnamon and rice",
            price = 425,
            category = "Drinks",
            merchantId = 101,
        ),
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
        merchantTags = listOf("Mexican", "Tacos", "Burritos"),
        categories = listOf(
            MenuCategory(id = 1, name = "Tacos", sortOrder = 0, itemIds = listOf(1001, 1002, 1003), merchantId = 101),
            MenuCategory(id = 2, name = "Burritos", sortOrder = 1, itemIds = listOf(1004, 1005), merchantId = 101),
            MenuCategory(id = 3, name = "Drinks", sortOrder = 2, itemIds = listOf(1006), merchantId = 101),
        ),
        items = menuItems,
    )

    private val cart = listOf(
        CartItem(
            menuItem = carnitasTaco,
            quantity = 2,
            selectedModifiers = listOf(
                SelectedModifier(modifierGroupId = 1, modifierId = 11, name = "Salsa verde"),
                SelectedModifier(modifierGroupId = 2, modifierId = 21, name = "Guacamole", price = 225),
            ),
            merchantId = 101,
            merchantName = "Taqueria del Sol",
        ),
        CartItem(
            menuItem = menuItems[3],
            merchantId = 101,
            merchantName = "Taqueria del Sol",
        ),
        CartItem(
            menuItem = menuItems[5],
            quantity = 2,
            merchantId = 101,
            merchantName = "Taqueria del Sol",
        ),
    )

    @PreviewTest
    @Preview(name = "1-nearby", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Nearby() {
        DynamicTheme(darkTheme = true) {
            HomeContent(merchants = merchants)
        }
    }

    @PreviewTest
    @Preview(name = "2-menu", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Menu() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(merchant = taqueria)
        }
    }

    @PreviewTest
    @Preview(name = "3-cart", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Cart() {
        DynamicTheme(darkTheme = true) {
            CartScreen(items = cart, onRemoveItem = {}, onCheckout = {})
        }
    }

    @PreviewTest
    @Preview(name = "4-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview4Expanded() {
        // Medium widths pair the nearby list with the merchant detail: the menu no
        // longer covers the list, so the listing captures both side by side.
        DynamicTheme(darkTheme = true) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(0.45f)) {
                    HomeContent(merchants = merchants)
                }
                Box(Modifier.weight(0.55f)) {
                    RestaurantContent(merchant = taqueria)
                }
            }
        }
    }

    private val deals = listOf(
        Deal(
            id = 201,
            title = "20% off tacos",
            description = "Save on every taco order this week",
            merchantId = 101,
            merchantName = "Taqueria del Sol",
            discountPercent = 20.0,
            minOrderCount = 3,
        ),
        Deal(
            id = 202,
            title = "$5 off your first poke bowl",
            description = "New-customer offer at Marina Poke",
            merchantId = 103,
            merchantName = "Marina Poke",
            discountAmount = 500,
        ),
    )

    private val orders = listOf(
        Order(
            id = 9001,
            uuid = "order-9001",
            createdAt = "2026-11-30T18:24:00Z",
            channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
            merchant = OrderMerchant(id = 101, name = "Taqueria del Sol"),
            foodTotal = 1_415,
            deliveryFee = 299,
            taxes = 128,
            orderTotal = 1_842,
            deliveredAt = "2026-11-30T19:02:00Z",
        ),
        Order(
            id = 9002,
            uuid = "order-9002",
            createdAt = "2026-11-28T12:10:00Z",
            merchant = OrderMerchant(id = 102, name = "Golden Wok"),
            foodTotal = 1_850,
            orderTotal = 2_102,
            deliveredAt = "2026-11-28T12:48:00Z",
        ),
    )

    private val trackingOrder = Order(
        id = 9003,
        uuid = "order-9003",
        createdAt = "2026-12-01T17:40:00Z",
        channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
        merchant = OrderMerchant(id = 101, name = "Taqueria del Sol"),
        foodTotal = 1_415,
        orderTotal = 1_842,
        courierName = "Alex",
    )

    private val customer = Customer(
        id = 42,
        email = "sam@example.com",
        firstName = "Sam",
        lastName = "Rivera",
        rewardPoints = 320,
    )

    @PreviewTest
    @Preview(name = "5-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Home() {
        DynamicTheme(darkTheme = true) {
            HomeContent(merchants = merchants)
        }
    }

    @PreviewTest
    @Preview(name = "6-deals", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Deals() {
        DynamicTheme(darkTheme = true) {
            DealsContent(deals = deals, progress = emptyMap(), loading = false)
        }
    }

    @PreviewTest
    @Preview(name = "7-orders", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Orders() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(orders = orders, loading = false, isLoggedIn = true)
        }
    }

    @PreviewTest
    @Preview(name = "8-account", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8Account() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                customer = customer,
                savings = CustomerSavings(customerSavings = 1_240, orderCount = 14),
                referrals = emptyList(),
                platformSavings = null,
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
    @Preview(name = "9-restaurant", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9Restaurant() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(merchant = taqueria)
        }
    }

    @PreviewTest
    @Preview(name = "10-checkout", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Checkout() {
        DynamicTheme(darkTheme = true) {
            CheckoutOrderContent(
                items = cart,
                isPickup = false,
                onPickupChange = {},
                addresses = emptyList(),
                addressesLoaded = true,
                selectedAddress = null,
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
                subtotal = 26.35,
                fetchingPrices = false,
                taxesDollars = null,
                deliveryFeeDollars = null,
                feesDollars = null,
                tipsDollars = null,
                rewardsApplied = 0.0,
                payTotal = null,
                displayTotal = null,
                error = null,
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-order-tracking", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11OrderTracking() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(order = trackingOrder, loading = false, orderId = 9003)
        }
    }

    @PreviewTest
    @Preview(name = "12-email-verification", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12EmailVerification() {
        DynamicTheme(darkTheme = true) {
            EmailVerificationContent(state = VerifyState.SUCCESS, onRetry = {}, onDone = {})
        }
    }

    @PreviewTest
    @Preview(name = "13-edit-profile-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview13EditProfileDialog() {
        DynamicTheme(darkTheme = true) {
            EditProfileDialog(customer = customer, onDismiss = {}, onSave = {})
        }
    }

    @PreviewTest
    @Preview(name = "14-delete-account-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview14DeleteAccountDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteAccountDialog(onDismiss = {}, onConfirm = {})
        }
    }

    @PreviewTest
    @Preview(name = "15-modifier-picker-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview15ModifierPickerDialog() {
        DynamicTheme(darkTheme = true) {
            ModifierDialog(item = carnitasTaco, onDismiss = {}, onConfirm = {})
        }
    }

    @PreviewTest
    @Preview(name = "16-pending-cart-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview16PendingCartDialog() {
        DynamicTheme(darkTheme = true) {
            PendingCartDialog(
                currentName = "Taqueria del Sol",
                newName = "Golden Wok",
                onDismiss = {},
                onConfirm = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "17-order-feedback-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview17OrderFeedbackDialog() {
        DynamicTheme(darkTheme = true) {
            OrderFeedbackDialog(onDismiss = {}, onSubmit = { _, _, _ -> })
        }
    }

    @PreviewTest
    @Preview(name = "18-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview18Loading() {
        DynamicTheme(darkTheme = true) {
            FoodDeliveryTabs(NavBackStack(arrayOf<Route>(Route.Loading))) {
                FoodDeliveryLoadingScreen()
            }
        }
    }
}
