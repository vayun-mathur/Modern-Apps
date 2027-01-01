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
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.FulfillmentMode
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodEstablishmentMenuResponse
import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.fooddelivery.network.FoodMenuCategory
import com.vayunmathur.fooddelivery.network.FoodModifierGroup
import com.vayunmathur.fooddelivery.network.FoodModifierOption
import com.vayunmathur.fooddelivery.network.FoodOrderStatusItem
import com.vayunmathur.fooddelivery.ui.dialogs.ModifierDialog
import com.vayunmathur.fooddelivery.ui.dialogs.PendingCartDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.NavBackStack

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store listing and route-coverage previews for `:fooddelivery`.
 * Every `Route` leaf has a corresponding `<n>-<route-key>` preview.
 */
class MetadataPreviews {
    private val establishments =
        listOf(
            FoodEstablishmentSummary(
                id = "taqueria-del-sol",
                provider = "ucp",
                name = "Taqueria del Sol",
                cuisine = "Mexican",
                address = "418 Valencia St, San Francisco, CA",
                rating = 4.8,
                reviewCount = 1_204L,
                priceLevel = "$$",
                deliveryFeeCents = 0L,
                etaMinutesMin = 20,
                etaMinutesMax = 30,
                isOpen = true,
            ),
            FoodEstablishmentSummary(
                id = "golden-wok",
                provider = "ucp",
                name = "Golden Wok",
                cuisine = "Chinese",
                address = "77 Clement St, San Francisco, CA",
                rating = 4.5,
                reviewCount = 862L,
                priceLevel = "$",
                deliveryFeeCents = 299L,
                etaMinutesMin = 25,
                etaMinutesMax = 35,
                isOpen = true,
            ),
            FoodEstablishmentSummary(
                id = "marina-poke",
                provider = "ucp",
                name = "Marina Poke",
                cuisine = "Hawaiian",
                address = "2201 Chestnut St, San Francisco, CA",
                rating = 4.6,
                reviewCount = 431L,
                priceLevel = "$$",
                isOpen = false,
            ),
            FoodEstablishmentSummary(
                id = "sunset-slice",
                provider = "ucp",
                name = "Sunset Slice",
                cuisine = "Pizza",
                address = "1300 Irving St, San Francisco, CA",
                rating = 4.3,
                reviewCount = 2_017L,
                priceLevel = "$",
                deliveryFeeCents = 199L,
                etaMinutesMin = 30,
                etaMinutesMax = 40,
                isOpen = false,
            ),
        )

    private val salsaGroup =
        FoodModifierGroup(
            id = "salsa",
            title = "Salsa",
            minSelect = 1,
            maxSelect = 1,
            required = true,
            options =
                listOf(
                    FoodModifierOption(id = "salsa-verde", title = "Salsa verde", defaultSelected = true),
                    FoodModifierOption(id = "salsa-roja", title = "Salsa roja"),
                    FoodModifierOption(id = "habanero", title = "Habanero", priceCents = 50L),
                ),
        )

    private val extrasGroup =
        FoodModifierGroup(
            id = "extras",
            title = "Add extras",
            maxSelect = 3,
            options =
                listOf(
                    FoodModifierOption(id = "guac", title = "Guacamole", priceCents = 225L),
                    FoodModifierOption(id = "queso", title = "Queso fresco", priceCents = 150L),
                    FoodModifierOption(id = "tortilla", title = "Extra tortilla", priceCents = 75L),
                ),
        )

    private val carnitasTaco =
        FoodDish(
            id = "carnitas-taco",
            title = "Carnitas taco",
            description = "Slow-braised pork shoulder, onion, cilantro, corn tortilla",
            priceCents = 495L,
            hasModifiers = true,
            modifierGroups = listOf(salsaGroup, extrasGroup),
        )

    private val burrito =
        FoodDish(
            id = "carne-asada-burrito",
            title = "Carne asada burrito",
            description = "Grilled steak, rice, black beans, pico de gallo, jack cheese",
            priceCents = 1_295L,
            hasModifiers = true,
            modifierGroups = listOf(extrasGroup),
        )

    private val horchata =
        FoodDish(
            id = "horchata",
            title = "Horchata",
            description = "House-made, cinnamon and rice",
            priceCents = 425L,
        )

    private val taqueriaMenu =
        FoodEstablishmentMenuResponse(
            establishment = establishments[0],
            categories =
                listOf(
                    FoodMenuCategory(
                        id = "tacos",
                        title = "Tacos",
                        dishes =
                            listOf(
                                carnitasTaco,
                                FoodDish(
                                    id = "al-pastor-taco",
                                    title = "Al pastor taco",
                                    description = "Adobada pork off the trompo, grilled pineapple",
                                    priceCents = 495L,
                                    hasModifiers = true,
                                    modifierGroups = listOf(salsaGroup),
                                ),
                            ),
                    ),
                    FoodMenuCategory(id = "burritos", title = "Burritos", dishes = listOf(burrito)),
                    FoodMenuCategory(id = "drinks", title = "Drinks", dishes = listOf(horchata)),
                ),
        )

    private val cart =
        listOf(
            CartItem(
                dish = carnitasTaco,
                quantity = 2,
                selectedModifiers =
                    listOf(
                        SelectedModifier(groupId = "salsa", optionId = "salsa-verde", title = "Salsa verde"),
                        SelectedModifier(groupId = "extras", optionId = "guac", title = "Guacamole", priceCents = 225L),
                    ),
                establishmentId = "taqueria-del-sol",
                establishmentName = "Taqueria del Sol",
                note = "Extra cilantro",
                lineId = "preview-line-1",
            ),
            CartItem(
                dish = burrito,
                quantity = 1,
                establishmentId = "taqueria-del-sol",
                establishmentName = "Taqueria del Sol",
                lineId = "preview-line-2",
            ),
            CartItem(
                dish = horchata,
                quantity = 2,
                establishmentId = "taqueria-del-sol",
                establishmentName = "Taqueria del Sol",
                lineId = "preview-line-3",
            ),
        )

    private val homeAddress =
        SavedAddress(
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

    private val workAddress =
        SavedAddress(
            id = "addr-work",
            label = "Work",
            addressStreet = "500 Market St",
            addressCity = "San Francisco",
            addressState = "CA",
            addressZip = "94105",
            isDefault = false,
        )

    private val orders =
        listOf(
            FoodOrderRecord(
                sessionId = "sess-9001",
                orderId = "ord-9001",
                label = "Order #9001",
                establishmentId = "taqueria-del-sol",
                establishmentName = "Taqueria del Sol",
                fulfillmentMode = "delivery",
                status = "out_for_delivery",
                eta = "18 min",
                totalCents = 2_485L,
                trackingUrl = "https://track.example.com/9001",
                items = listOf(FoodOrderStatusItem(title = "Carnitas taco", quantity = 2)),
            ),
            FoodOrderRecord(
                sessionId = "sess-9002",
                orderId = "ord-9002",
                label = "Order #9002",
                establishmentId = "golden-wok",
                establishmentName = "Golden Wok",
                fulfillmentMode = "pickup",
                status = "pending_checkout",
                totalCents = 1_850L,
                continueUrl = "https://checkout.example.com/sess-9002",
                items = listOf(FoodOrderStatusItem(title = "Dan dan noodles", quantity = 1)),
            ),
        )

    @PreviewTest
    @Preview(name = "1-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Home() {
        DynamicTheme(darkTheme = true) {
            HomeContent(
                establishments = establishments,
                locationDisplay = "San Francisco, CA",
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-restaurant", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Restaurant() {
        DynamicTheme(darkTheme = true) {
            RestaurantContent(menu = taqueriaMenu)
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
        DynamicTheme(darkTheme = true) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(0.45f)) {
                    HomeContent(establishments = establishments, locationDisplay = "San Francisco, CA")
                }
                Box(Modifier.weight(0.55f)) {
                    RestaurantContent(menu = taqueriaMenu)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "5-orders", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Orders() {
        DynamicTheme(darkTheme = true) {
            OrdersContent(orders = orders, loading = false)
        }
    }

    @PreviewTest
    @Preview(name = "6-account", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Account() {
        DynamicTheme(darkTheme = true) {
            AccountContent(
                addresses = listOf(homeAddress, workAddress),
                addressesLoaded = true,
                addressForm = AddressFormState(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-checkout", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Checkout() {
        DynamicTheme(darkTheme = true) {
            CheckoutBody(
                items = cart,
                fulfillmentMode = FulfillmentMode.DELIVERY,
                onFulfillmentChange = {},
                scheduledAt = "",
                onScheduledAtChange = {},
                addresses = listOf(homeAddress),
                addressesLoaded = true,
                selectedAddress = homeAddress,
                onAddressSelect = {},
                session = null,
                submitting = false,
                errorMessage = null,
                onCreateCheckout = {},
                onContinueCheckout = {},
                onViewOrders = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-order-tracking", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8OrderTracking() {
        DynamicTheme(darkTheme = true) {
            OrderTrackingContent(order = orders[0], loading = false, sessionId = "sess-9001")
        }
    }

    @PreviewTest
    @Preview(name = "9-modifier-picker-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview9ModifierPickerDialog() {
        DynamicTheme(darkTheme = true) {
            ModifierDialog(dish = carnitasTaco, onDismiss = {}, onConfirm = { _, _ -> })
        }
    }

    @PreviewTest
    @Preview(name = "10-pending-cart-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview10PendingCartDialog() {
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
