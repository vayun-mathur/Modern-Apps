package com.vayunmathur.shop.ui

import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.OrderShipment
import com.vayunmathur.shop.data.OrderTracking
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.data.ShopProfile

/**
 * Deterministic UI selectors, domain fixtures, and JSON payloads shared by `:shop` E2E tests.
 * All timestamps and IDs are fixed constants; no live merchant, checkout, or payment URLs.
 */
internal object ShopE2eFixtures {
    const val MAIN_ACTIVITY = "com.vayunmathur.shop.MainActivity"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    // Navigation tabs
    const val TAB_SEARCH = "Search"
    const val TAB_CART = "Cart"
    const val TAB_ORDERS = "Orders"
    const val TAB_PROFILE = "Profile"

    // ProfileSetup / Profile tab
    const val PROFILE_SETUP_HEADING = "Add your details to start shopping."
    const val PROFILE_TITLE = "Profile"
    const val FIELD_FIRST_NAME = "First name"
    const val FIELD_LAST_NAME = "Last name"
    const val FIELD_EMAIL = "Email"
    const val FIELD_PHONE = "Phone (e.g. +14155550123)"
    const val DELIVERY_ADDRESS_HEADING = "Delivery address"
    const val FIELD_STREET = "Street address"
    const val FIELD_CITY = "City"
    const val FIELD_STATE = "State / province"
    const val FIELD_COUNTRY = "Country (e.g. US)"
    const val FIELD_POSTAL = "Postal code"
    const val BUTTON_CONTINUE = "Continue"
    const val BUTTON_SAVE = "Save"
    const val VALIDATION_MISSING = "Enter name, email, and phone."
    const val VALIDATION_EMAIL = "Enter a valid email address."
    const val VALIDATION_PHONE = "Use international format, e.g. +14155550123."
    const val VALIDATION_ADDRESS_CORE = "Enter street, city, and two-letter country code."
    const val VALIDATION_ADDRESS_REGION = "Enter state or province and postal code."

    // Search tab
    const val SEARCH_INITIAL_TITLE = "Find products"
    const val SEARCH_INITIAL_MESSAGE = "Enter a search term"
    const val SEARCH_NO_PRODUCTS = "No products found"
    const val SEARCH_FAILED = "Search failed"
    const val BUTTON_RETRY = "Retry"
    const val DESC_CLOSE = "Close"

    // Product detail
    const val PRICE_LABEL = "Price"
    const val OPTIONS_LABEL = "Options"
    const val OUT_OF_STOCK = "Out of stock"
    const val BUTTON_ADD_TO_CART = "Add to cart"
    const val BUTTON_BUY_NOW = "Buy now"
    const val DESC_INCREASE_QTY = "Increase quantity"
    const val DESC_DECREASE_QTY = "Decrease quantity"
    const val DESC_QTY_TWO = "Quantity: 2"
    const val DESC_QTY_THREE = "Quantity: 3"

    // Cart tab
    const val CART_EMPTY = "Your cart is empty"
    const val ESTIMATED_SUBTOTAL = "Estimated subtotal"
    const val BUTTON_CHECKOUT = "Checkout"
    const val BUTTON_REMOVE = "Remove"

    // Orders tab
    const val ORDERS_TITLE = "Orders"
    const val NO_ORDERS_TEXT = "No orders yet"
    const val STATUS_PENDING = "Payment not confirmed"
    const val STATUS_SHIPPED = "Shipped"
    const val STATUS_IN_TRANSIT = "In transit"
    const val STATUS_DELIVERED = "Delivered"
    const val BUTTON_CONTINUE_IN_BROWSER = "Continue in browser"
    const val BUTTON_VIEW_ORDER = "View order"
    const val BUTTON_TRACK_PACKAGE = "Track package"
    const val BUTTON_ADD_ORDER = "Add order"
    const val BUTTON_COPY_TRACKING = "Copy tracking"
    const val BUTTON_MARK_DELIVERED = "Mark delivered"
    const val DIALOG_TRACK_SHIPMENT = "Track shipment"
    const val DIALOG_EDIT_SHIPMENT = "Edit shipment"
    const val FIELD_SHIPMENT_TITLE = "Item or order name"
    const val FIELD_SHIPMENT_SENDER = "Store or sender (optional)"
    const val FIELD_TRACKING_NUMBER = "Tracking number"
    const val FIELD_SHIPMENT_NOTES = "Notes (optional)"
    const val DESC_EDIT = "Edit"
    const val DESC_DELETE = "Delete"

    // Seeded single-variant product
    const val SEARCH_TERM = "Trail Shoe"
    const val SEEDED_PRODUCT_TITLE = "Seeded Trail Shoe"
    const val SEEDED_DESCRIPTION = "Seeded for e2e"
    const val STORE_TRAIL = "Trail Store"
    const val STORE_TRAIL_DOMAIN = "shop.example.com"
    const val STORE_CAMP = "Camp Co"
    const val STORE_CAMP_DOMAIN = "camp.example.com"
    const val STORE_KITCHEN = "Kitchen Goods"
    const val STORE_KITCHEN_DOMAIN = "kitchen.example.com"
    const val SEEDED_PRICE = "$50.00"
    const val SEEDED_PRICE_FROM = "From $50.00"
    const val CART_LINE_QTY_TWO = "$50.00 × 2"
    const val CART_LINE_QTY_FOUR = "$50.00 × 4"
    const val CART_SUBTOTAL_TWO = "$100.00"
    const val CART_SUBTOTAL_FOUR = "$200.00"
    const val DESC_REMOVE_TRAIL_SHOE = "Remove Seeded Trail Shoe"
    const val DESC_REMOVE_CAMP_MUG = "Remove Camp Mug"

    // Seeded multi-variant product
    const val PACK_TITLE = "Canvas Pack"
    const val PACK_VARIANT_SMALL = "Small"
    const val PACK_VARIANT_LARGE = "Large"
    const val PACK_VARIANT_XL = "XL"
    const val DESC_SELECT_LARGE_PACK = "Select Large, $60.00"
    const val DESC_SELECTED_LARGE_PACK = "Large, $60.00"
    const val PACK_PRICE_LARGE = "$60.00"
    const val PACK_CART_QTY_TWO = "$60.00 × 2"
    const val PACK_SUBTOTAL_TWO = "$120.00"

    // Scoped vs unscoped search fixtures
    const val SCOPED_PRODUCT_TITLE = "Scoped Trail Boot"
    const val UNSCOPED_PRODUCT_TITLE = "Global Hiking Boot"
    const val SCOPE_CHIP_TRAIL = "Results from Trail Store"
    const val DESC_CLEAR_SCOPE_TRAIL = "Clear store filter for Trail Store"

    // Deep links
    const val CART_DEEP_LINK = "shop://cart"
    const val MERCHANT_PRODUCT_URL = "https://shop.example.com/products/seeded-trail-shoe"
    const val MERCHANT_SEARCH_URL = "https://shop.example.com/search?q=boots"

    // Deterministic timestamps
    const val FIXED_PENDING_PLACED_MS = 1_760_000_000_000L
    const val FIXED_COMPLETED_PLACED_MS = 1_760_000_100_000L

    val VALID_PROFILE =
        ShopProfile(
            firstName = "Ada",
            lastName = "Lovelace",
            email = "ada@example.com",
            phone = "+14155550123",
        )

    val SEEDED_CART_TRAIL_SHOE =
        CartLine(
            variantId = "v71",
            productTitle = SEEDED_PRODUCT_TITLE,
            variantTitle = "Default",
            unitPrice = Money(5_000, "USD"),
            platformId = "shopify",
            shopDomain = STORE_TRAIL_DOMAIN,
            quantity = 2,
            storeName = STORE_TRAIL,
        )

    val SEEDED_CART_CAMP_MUG =
        CartLine(
            variantId = "v88",
            productTitle = "Camp Mug",
            variantTitle = "12 oz",
            unitPrice = Money(2_500, "USD"),
            platformId = "shopify",
            shopDomain = STORE_CAMP_DOMAIN,
            quantity = 1,
            storeName = STORE_CAMP,
        )

    val PENDING_ORDER =
        PlacedOrder(
            checkoutId = "chk-pending-e2e",
            placedAtMs = FIXED_PENDING_PLACED_MS,
            total = Money(5_000, "USD"),
            itemCount = 1,
            continueUrl = "https://shop.example.com/checkout/pending-e2e",
            status = "pending",
            platformId = "shopify",
            shopDomain = STORE_TRAIL_DOMAIN,
            storeName = STORE_TRAIL,
            trackingToken = "",
        )

    val COMPLETED_ORDER =
        PlacedOrder(
            checkoutId = "chk-completed-e2e",
            placedAtMs = FIXED_COMPLETED_PLACED_MS,
            total = Money(12_000, "USD"),
            itemCount = 2,
            continueUrl = "https://kitchen.example.com/orders/1042",
            status = "completed",
            platformId = "shopify",
            shopDomain = STORE_KITCHEN_DOMAIN,
            storeName = STORE_KITCHEN,
            orderId = "ord-1042",
            trackingToken = "",
            tracking =
                OrderTracking(
                    orderId = "ord-1042",
                    label = "#1042",
                    permalinkUrl = "https://kitchen.example.com/orders/1042",
                    currency = "USD",
                    total = 12_000,
                    status = "shipped",
                    refundedTotal = 500,
                    shipments =
                        listOf(
                            OrderShipment(
                                trackingNumber = "1Z999AA101",
                                trackingUrl = "https://track.example.com/1Z999AA101",
                                carrier = "UPS",
                                status = "in_transit",
                                description = "Arrived at regional hub",
                                occurredAt = "2025-10-14T12:00:00Z",
                            ),
                        ),
                    updatedAtMs = FIXED_COMPLETED_PLACED_MS,
                ),
        )

    const val EMPTY_SEARCH_JSON = """{"products":[]}"""
    const val EMPTY_ORDER_STATUS_JSON = """{"orders":[]}"""
    const val SERVER_ERROR_JSON =
        """{"error":{"code":"transport","message":"Couldn't reach the store. Try again."}}"""

    const val TRAIL_MERCHANT_JSON =
        """{"id":"m-trail","name":"Trail Store","domain":"shop.example.com","siteUrl":"https://shop.example.com"}"""

    private const val SEEDED_PRODUCT_BODY =
        """{"id":"gid://shopify/Product/71","title":"Seeded Trail Shoe","description":"Seeded for e2e",""" +
            """"descriptionHtml":"","priceRange":{"amount":5000,"currency":"USD"},"priceRangeMax":null,""" +
            """"url":"https://shop.example.com/products/seeded-trail-shoe","platformId":"shopify",""" +
            """"shopDomain":"shop.example.com","images":[],"variants":[{"id":"v71","title":"Default",""" +
            """"price":{"amount":5000,"currency":"USD"},"available":true,"optionValues":[],""" +
            """"storeName":"Trail Store","shopDomain":"shop.example.com","selectedOptions":[]}],""" +
            """"checkoutEligible":true,"storeName":"Trail Store"}"""

    const val SEEDED_SEARCH_JSON = """{"products":[$SEEDED_PRODUCT_BODY]}"""
    const val SEEDED_PRODUCT_JSON = """{"product":$SEEDED_PRODUCT_BODY}"""

    private const val MULTI_VARIANT_PRODUCT_BODY =
        """{"id":"gid://shopify/Product/90","title":"Canvas Pack","description":"Durable daypack",""" +
            """"descriptionHtml":"","priceRange":{"amount":4000,"currency":"USD"},""" +
            """"priceRangeMax":{"amount":7500,"currency":"USD"},""" +
            """"url":"https://shop.example.com/products/canvas-pack","platformId":"shopify",""" +
            """"shopDomain":"shop.example.com","images":[],"variants":[""" +
            """{"id":"v-small","title":"Small","price":{"amount":4000,"currency":"USD"},"available":true,""" +
            """"optionValues":["Small"],"storeName":"Trail Store",""" +
            """"shopDomain":"shop.example.com","selectedOptions":[]},""" +
            """{"id":"v-large","title":"Large","price":{"amount":6000,"currency":"USD"},"available":true,""" +
            """"optionValues":["Large"],"storeName":"Trail Store",""" +
            """"shopDomain":"shop.example.com","selectedOptions":[]},""" +
            """{"id":"v-xl","title":"XL","price":{"amount":7500,"currency":"USD"},"available":false,""" +
            """"optionValues":["XL"],"storeName":"Trail Store",""" +
            """"shopDomain":"shop.example.com","selectedOptions":[]}""" +
            """],"checkoutEligible":true,"storeName":"Trail Store"}"""

    const val MULTI_VARIANT_SEARCH_JSON = """{"products":[$MULTI_VARIANT_PRODUCT_BODY]}"""
    const val MULTI_VARIANT_PRODUCT_JSON = """{"product":$MULTI_VARIANT_PRODUCT_BODY}"""

    const val SCOPED_SEARCH_JSON =
        """{"products":[{"id":"gid://shopify/Product/91","title":"Scoped Trail Boot","description":"Trail boot",""" +
            """"descriptionHtml":"","priceRange":{"amount":8000,"currency":"USD"},"priceRangeMax":null,""" +
            """"url":"https://shop.example.com/products/scoped-trail-boot","platformId":"shopify",""" +
            """"shopDomain":"shop.example.com","images":[],"variants":[{"id":"v91","title":"Default",""" +
            """"price":{"amount":8000,"currency":"USD"},"available":true,"optionValues":[],""" +
            """"storeName":"Trail Store","shopDomain":"shop.example.com","selectedOptions":[]}],""" +
            """"checkoutEligible":true,"storeName":"Trail Store"}]}"""

    const val UNSCOPED_SEARCH_JSON =
        """{"products":[{"id":"gid://shopify/Product/92","title":"Global Hiking Boot","description":"Global boot",""" +
            """"descriptionHtml":"","priceRange":{"amount":9500,"currency":"USD"},"priceRangeMax":null,""" +
            """"url":"https://global.example.com/products/global-hiking-boot","platformId":"shopify",""" +
            """"shopDomain":"global.example.com","images":[],"variants":[{"id":"v92","title":"Default",""" +
            """"price":{"amount":9500,"currency":"USD"},"available":true,"optionValues":[],""" +
            """"storeName":"Global Outfitters","shopDomain":"global.example.com","selectedOptions":[]}],""" +
            """"checkoutEligible":true,"storeName":"Global Outfitters"}]}"""
}
