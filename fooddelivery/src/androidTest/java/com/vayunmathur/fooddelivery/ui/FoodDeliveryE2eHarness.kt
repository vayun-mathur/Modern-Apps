package com.vayunmathur.fooddelivery.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.fooddelivery.MainActivity
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.ApiResponse
import com.vayunmathur.fooddelivery.data.AuthToken
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.CheckoutDraft
import com.vayunmathur.fooddelivery.data.CheckoutDraftStore
import com.vayunmathur.fooddelivery.data.CheckoutRequest
import com.vayunmathur.fooddelivery.data.CheckoutResponse
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.CustomerSavings
import com.vayunmathur.fooddelivery.data.Deal
import com.vayunmathur.fooddelivery.data.DealProgress
import com.vayunmathur.fooddelivery.data.DriverLocation
import com.vayunmathur.fooddelivery.data.FeedbackRequest
import com.vayunmathur.fooddelivery.data.MenuCategory
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.Merchant
import com.vayunmathur.fooddelivery.data.MerchantDetail
import com.vayunmathur.fooddelivery.data.MerchantRewards
import com.vayunmathur.fooddelivery.data.Modifier
import com.vayunmathur.fooddelivery.data.ModifierGroup
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.data.OrderAddress
import com.vayunmathur.fooddelivery.data.OrderItem
import com.vayunmathur.fooddelivery.data.OrderItemModifier
import com.vayunmathur.fooddelivery.data.OrderMerchant
import com.vayunmathur.fooddelivery.data.OrderRewards
import com.vayunmathur.fooddelivery.data.PlatformSavings
import com.vayunmathur.fooddelivery.data.Referral
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesCore
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.network.SimpleResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException

/**
 * Shared deterministic offline fixtures, fake Bites transport, store seeders,
 * and UiAutomator helpers for `:fooddelivery` instrumented E2E tests.
 */
internal object FoodDeliveryE2eFixtures {
    const val FIXED_SAVED_AT_MS = 1_768_500_000_000L

    val homeAddress =
        SavedAddress(
            id = "e2e-addr-home",
            label = "Apartment",
            addressStreet = "1 Main Street",
            addressCity = "Springfield",
            addressState = "IL",
            addressZip = "62701",
            aptUnit = "4B",
            gateCode = "#1234",
            deliveryInstructions = "Leave at front door",
            latitude = 37.5,
            longitude = -122.3,
            isDefault = true,
        )

    val workAddress =
        SavedAddress(
            id = "e2e-addr-work",
            label = "Office",
            addressStreet = "500 Market Street",
            addressCity = "San Francisco",
            addressState = "CA",
            addressZip = "94105",
            aptUnit = "Suite 12",
            gateCode = "",
            deliveryInstructions = "Call lobby desk",
            latitude = 37.79,
            longitude = -122.40,
            isDefault = false,
        )

    val spiceGroup =
        ModifierGroup(
            id = 1,
            name = "Spice Level",
            required = true,
            minSelections = 1,
            maxSelections = 1,
            modifiers =
                listOf(
                    Modifier(id = 101, name = "Mild", price = 0),
                    Modifier(id = 102, name = "Spicy", price = 50),
                ),
        )

    val extrasGroup =
        ModifierGroup(
            id = 2,
            name = "Extras",
            required = false,
            minSelections = 0,
            maxSelections = 2,
            modifiers =
                listOf(
                    Modifier(id = 201, name = "Extra Cheese", price = 100),
                    Modifier(id = 202, name = "Bacon", price = 200),
                ),
        )

    val customBurger =
        MenuItem(
            id = 10,
            name = "Burger",
            description = "Chargrilled beef patty with house sauce",
            price = 999,
            category = "Mains",
            merchantId = 1,
            doordashPrice = 1250,
            modifierGroups = listOf(spiceGroup, extrasGroup),
        )

    val simpleFries =
        MenuItem(
            id = 11,
            name = "Fries",
            description = "Crispy golden potato strips",
            price = 400,
            category = "Sides",
            merchantId = 1,
        )

    val simpleBurger =
        MenuItem(
            id = 12,
            name = "Classic Melt",
            description = "Toasted brioche with cheddar",
            price = 899,
            category = "Mains",
            merchantId = 1,
        )

    val unavailableItem =
        MenuItem(
            id = 13,
            name = "Sold Out Shake",
            description = "Hidden when unavailable",
            price = 500,
            isAvailable = false,
            isInStock = false,
            category = "Sides",
            merchantId = 1,
        )

    val pastaItem =
        MenuItem(
            id = 20,
            name = "Pasta",
            description = "Fresh tagliatelle with basil pesto",
            price = 1200,
            category = "Mains",
            merchantId = 2,
        )

    val burgerBarnSummary =
        Merchant(
            id = 1,
            name = "Burger Barn",
            addressStreet = "100 Main St",
            addressCity = "Springfield",
            addressState = "IL",
            latitude = 37.5,
            longitude = -122.3,
            isOpen = true,
            nextOpenWindow = "Open until 10:00 PM",
            averageRating = 4.5,
            totalRatings = 120,
            rewardsPercentage = 5.0,
            merchantTags = listOf("American", "Burgers"),
            doordashMarkup = 1000,
            doordashMarkupComparison = 1400,
            distance = 0.4,
        )

    val pastaPalaceSummary =
        Merchant(
            id = 2,
            name = "Pasta Palace",
            addressStreet = "200 Oak Ave",
            addressCity = "Springfield",
            addressState = "IL",
            latitude = 37.52,
            longitude = -122.32,
            isOpen = false,
            closingTime = "Closed · opens 11:00 AM",
            averageRating = 4.7,
            totalRatings = 85,
            merchantTags = listOf("Italian", "Pasta"),
            distance = 1.2,
        )

    val burgerBarnDetail =
        MerchantDetail(
            id = 1,
            name = "Burger Barn",
            addressStreet = "100 Main St",
            addressCity = "Springfield",
            addressState = "IL",
            latitude = 37.5,
            longitude = -122.3,
            isOpen = true,
            nextOpenWindow = "Open until 10:00 PM",
            averageRating = 4.5,
            totalRatings = 120,
            rewardsPercentage = 5.0,
            merchantTags = listOf("American", "Burgers"),
            categories =
                listOf(
                    MenuCategory(id = 1, name = "Mains", sortOrder = 0, itemIds = listOf(10, 12), merchantId = 1),
                    MenuCategory(id = 2, name = "Sides", sortOrder = 1, itemIds = listOf(11, 13), merchantId = 1),
                ),
            items = listOf(customBurger, simpleBurger, simpleFries, unavailableItem),
        )

    val pastaPalaceDetail =
        MerchantDetail(
            id = 2,
            name = "Pasta Palace",
            addressStreet = "200 Oak Ave",
            addressCity = "Springfield",
            addressState = "IL",
            latitude = 37.52,
            longitude = -122.32,
            isOpen = true,
            averageRating = 4.7,
            totalRatings = 85,
            merchantTags = listOf("Italian", "Pasta"),
            categories =
                listOf(
                    MenuCategory(id = 1, name = "Mains", sortOrder = 0, itemIds = listOf(20), merchantId = 2),
                ),
            items = listOf(pastaItem),
        )

    val emptyMenuDetail =
        MerchantDetail(
            id = 3,
            name = "Empty Kitchen",
            isOpen = true,
            categories = emptyList(),
            items = emptyList(),
        )

    val dollarDeal =
        Deal(
            id = 42,
            title = "Seeded Five Dollar Deal",
            description = "Save five dollars on burgers",
            merchantId = 1,
            merchantName = "Burger Barn",
            discountAmount = 500,
            discountPercent = 0.0,
            isActive = true,
            minOrderCount = 5,
        )

    val percentDeal =
        Deal(
            id = 43,
            title = "Twenty Percent Pasta Offer",
            description = "Unlocked loyalty discount",
            merchantId = 2,
            merchantName = "Pasta Palace",
            discountAmount = 0,
            discountPercent = 20.0,
            isActive = true,
            minOrderCount = 2,
        )

    val inactiveDeal =
        Deal(
            id = 44,
            title = "Expired Secret Deal",
            description = "Must not be shown",
            merchantId = 1,
            merchantName = "Burger Barn",
            discountAmount = 300,
            isActive = false,
            minOrderCount = 0,
        )

    val deliveredOrder =
        Order(
            id = 7,
            uuid = "order-uuid-7",
            createdAt = "2026-01-02T12:00:00Z",
            channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
            merchant = OrderMerchant(id = 1, name = "Burger Barn"),
            orderItems =
                listOf(
                    OrderItem(
                        id = 1,
                        name = "Burger",
                        quantity = 1,
                        price = 999,
                        modifiers = listOf(OrderItemModifier(name = "Extra Cheese", price = 100)),
                    ),
                ),
            foodTotal = 999,
            taxes = 90,
            orderTotal = 1089,
            deliveredAt = "2026-01-02T13:00:00Z",
        )

    val activeDeliveryOrder =
        Order(
            id = 8,
            uuid = "order-uuid-8",
            createdAt = "2026-01-03T18:00:00Z",
            channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
            merchant = OrderMerchant(id = 1, name = "Burger Barn", latitude = 37.5, longitude = -122.3),
            address =
                OrderAddress(
                    addressStreet = "1 Main Street",
                    addressCity = "Springfield",
                    addressState = "IL",
                    addressZip = "62701",
                    latitude = 37.52,
                    longitude = -122.32,
                ),
            driverLocations = listOf(DriverLocation(latitude = 37.508, longitude = -122.308)),
            courierName = "Alex Courier",
            courierPhone = "+15559876543",
            pickedupAt = "2026-01-03T18:15:00Z",
            liveDeliveryEta = "2026-01-03T18:30:00Z",
            deliveryTrackingUrl = "https://track.example.com/order-8",
            orderItems = listOf(OrderItem(id = 2, name = "Fries", quantity = 2, price = 400)),
            foodTotal = 800,
            orderTotal = 1171,
        )

    val activePickupOrder =
        Order(
            id = 9,
            uuid = "order-uuid-9",
            createdAt = "2026-01-03T19:00:00Z",
            channel = "ORDER_CHANNEL_STOREFRONT_PICKUP",
            merchant = OrderMerchant(id = 2, name = "Pasta Palace"),
            driverReachedMerchantAt = "2026-01-03T19:15:00Z",
            orderItems = listOf(OrderItem(id = 3, name = "Pasta", quantity = 1, price = 1200)),
            foodTotal = 1200,
            orderTotal = 1308,
        )

    val arrivingOrder =
        Order(
            id = 10,
            uuid = "order-uuid-10",
            createdAt = "2026-01-03T19:30:00Z",
            channel = "ORDER_CHANNEL_STOREFRONT_DELIVERY",
            merchant = OrderMerchant(id = 1, name = "Burger Barn", latitude = 37.5, longitude = -122.3),
            address = OrderAddress(latitude = 37.51, longitude = -122.31),
            driverLocations = listOf(DriverLocation(latitude = 37.5101, longitude = -122.3101)),
            courierName = "Jordan",
            pickedupAt = "2026-01-03T19:40:00Z",
            liveDeliveryEta = "2099-01-03T19:50:00Z",
            foodTotal = 999,
            orderTotal = 1388,
        )

    val customer =
        Customer(
            id = 42,
            uuid = "cust-uuid-42",
            email = "sam@example.com",
            phone = "+15551234567",
            firstName = "Sam",
            lastName = "Rivera",
            rewardPoints = 320,
            totalCustomerSavings = 1240,
        )

    val customerSavings = CustomerSavings(customerSavings = 1240, orderCount = 6)
    val platformSavings = PlatformSavings(totalCustomerSavings = 124500)
    val referrals = listOf(Referral(id = 1, referredById = 42, code = "REF-SAM1", status = "Completed"))

    val deterministicToken =
        AuthToken(
            accessToken = "e2e-access-token",
            refreshToken = "e2e-refresh-token",
            tokenType = "Bearer",
            expiresIn = 3600,
        )
}

/**
 * Deterministic in-process Bites backend installed into [BitesCore.transport].
 * Never touches the real network or Stripe.
 */
internal class FakeBitesBackend {
    var merchants: List<Merchant> =
        listOf(
            FoodDeliveryE2eFixtures.burgerBarnSummary,
            FoodDeliveryE2eFixtures.pastaPalaceSummary,
        )
    var merchantDetails: MutableMap<Int, MerchantDetail> =
        mutableMapOf(
            1 to FoodDeliveryE2eFixtures.burgerBarnDetail,
            2 to FoodDeliveryE2eFixtures.pastaPalaceDetail,
            3 to FoodDeliveryE2eFixtures.emptyMenuDetail,
        )
    var deals: List<Deal> =
        listOf(
            FoodDeliveryE2eFixtures.dollarDeal,
            FoodDeliveryE2eFixtures.percentDeal,
            FoodDeliveryE2eFixtures.inactiveDeal,
        )
    var dealProgress: MutableMap<Int, DealProgress> =
        mutableMapOf(
            42 to DealProgress(ordersCount = 2, isComplete = false),
            43 to DealProgress(ordersCount = 2, isComplete = true),
        )
    var merchantActiveDeals: MutableMap<Int, List<Deal>> =
        mutableMapOf(
            1 to listOf(FoodDeliveryE2eFixtures.dollarDeal),
        )
    var orders: MutableList<Order> =
        mutableListOf(
            FoodDeliveryE2eFixtures.deliveredOrder,
            FoodDeliveryE2eFixtures.activeDeliveryOrder,
            FoodDeliveryE2eFixtures.activePickupOrder,
        )
    var customer: Customer = FoodDeliveryE2eFixtures.customer
    var customerSavings: CustomerSavings = FoodDeliveryE2eFixtures.customerSavings
    var platformSavings: PlatformSavings = FoodDeliveryE2eFixtures.platformSavings
    var referrals: List<Referral> = FoodDeliveryE2eFixtures.referrals
    var merchantRewards: MutableMap<Int, MerchantRewards> = mutableMapOf()
    var orderRewardsCents: Int = 0
    var checkoutServiceable: Boolean = true
    var checkoutFails: Boolean = false
    var checkoutClientSecret: String = ""
    var emailVerifyFailuresRemaining: Int = 0
    var validOtpCode: String = "123456"

    val recordedCheckoutRequests: MutableList<CheckoutRequest> = mutableListOf()
    val recordedFeedback: MutableList<FeedbackRequest> = mutableListOf()
    val pickedUpOrderUuids: MutableList<String> = mutableListOf()
    var profileUpdateCount: Int = 0
    var deleteAccountCount: Int = 0
    var sendVerificationEmailCount: Int = 0

    fun asTransport(): suspend (String, String, Map<String, String>, String?) -> SimpleResponse =
        { url, method, _, body -> handle(url, method, body) }

    private fun handle(
        url: String,
        method: String,
        body: String?,
    ): SimpleResponse =
        when {
            url.contains("/auth/verify_phone") ->
                SimpleResponse(200, "", """{"state_id":"e2e-state-1"}""", emptyMap(), url)

            url.contains("/auth/token") -> {
                if (body?.contains("code=$validOtpCode") == true) {
                    val json =
                        BitesCore.json.encodeToString(
                            AuthToken.serializer(),
                            FoodDeliveryE2eFixtures.deterministicToken,
                        )
                    SimpleResponse(200, "", json, emptyMap(), url)
                } else {
                    SimpleResponse(401, "", """{"message":"Invalid code"}""", emptyMap(), url)
                }
            }

            url.contains("/merchants/all/stores") -> {
                val payload =
                    BitesCore.json.encodeToString(
                        ApiResponse.serializer(
                            com.vayunmathur.fooddelivery.data.MerchantsWrapper
                                .serializer(),
                        ),
                        ApiResponse(
                            data =
                                com.vayunmathur.fooddelivery.data
                                    .MerchantsWrapper(merchants = merchants),
                        ),
                    )
                SimpleResponse(200, "", payload, emptyMap(), url)
            }

            url.contains("/checkout") && method == "POST" -> handleCheckout(url, body)

            url.contains("/merchants/") -> {
                val id =
                    url
                        .substringAfter("/merchants/")
                        .substringBefore("/")
                        .substringBefore("?")
                        .toIntOrNull()
                val detail = id?.let { merchantDetails[it] }
                if (detail != null) {
                    okData(url, detail, MerchantDetail.serializer())
                } else {
                    SimpleResponse(404, "", "{}", emptyMap(), url)
                }
            }

            url.contains("/deals/merchant/") && url.contains("/active") -> {
                val id = url.substringAfter("/deals/merchant/").substringBefore("/").toIntOrNull()
                val active = id?.let { merchantActiveDeals[it] }.orEmpty()
                okData(url, active, ListSerializer(Deal.serializer()))
            }

            url.contains("/deals/") && url.contains("/progress") -> {
                val id = url.substringAfter("/deals/").substringBefore("/progress").toIntOrNull()
                val progress = id?.let { dealProgress[it] }
                if (progress != null) {
                    okData(url, progress, DealProgress.serializer())
                } else {
                    SimpleResponse(404, "", "{}", emptyMap(), url)
                }
            }

            url.contains("/deals") -> okData(url, deals, ListSerializer(Deal.serializer()))

            url.contains("/orders/past/all") -> okData(url, orders.toList(), ListSerializer(Order.serializer()))

            url.contains("/orders/pickUpOrder/") -> {
                val uuid = url.substringAfter("/orders/pickUpOrder/").substringBefore("?")
                pickedUpOrderUuids.add(uuid)
                val idx = orders.indexOfFirst { it.uuid == uuid }
                if (idx >= 0) {
                    orders[idx] = orders[idx].copy(pickedupAt = "2026-01-03T19:25:00Z")
                    SimpleResponse(200, "", "{}", emptyMap(), url)
                } else {
                    SimpleResponse(404, "", "{}", emptyMap(), url)
                }
            }

            url.contains("/orders/me/savings") -> okData(url, customerSavings, CustomerSavings.serializer())

            url.contains("/orders/savings/platform") -> okData(url, platformSavings, PlatformSavings.serializer())

            url.contains("/orders/") && url.contains("/rewards") ->
                okData(
                    url,
                    OrderRewards(rewardsAvailable = orderRewardsCents, rewardsRate = 0.05),
                    OrderRewards.serializer(),
                )

            url.contains("/orders/") && url.contains("/feedback") && method == "POST" -> {
                body?.let {
                    recordedFeedback.add(BitesCore.json.decodeFromString(FeedbackRequest.serializer(), it))
                }
                SimpleResponse(200, "", "{}", emptyMap(), url)
            }

            url.contains("/customers/me/rewards") ->
                okData(url, merchantRewards.values.toList(), ListSerializer(MerchantRewards.serializer()))

            url.endsWith("/customers/me") && method == "GET" -> okData(url, customer, Customer.serializer())

            url.endsWith("/customers/me") && method == "POST" -> {
                profileUpdateCount++
                body?.let { customer = BitesCore.json.decodeFromString(Customer.serializer(), it) }
                okData(url, customer, Customer.serializer())
            }

            url.endsWith("/customers/me") && method == "DELETE" -> {
                deleteAccountCount++
                SimpleResponse(200, "", "{}", emptyMap(), url)
            }

            url.contains("/customers/getReferrals") -> okData(url, referrals, ListSerializer(Referral.serializer()))

            url.contains("/customers/send-email-verification") -> {
                sendVerificationEmailCount++
                SimpleResponse(200, "", "{}", emptyMap(), url)
            }

            url.contains("/customers/verify-email/") -> {
                if (emailVerifyFailuresRemaining > 0) {
                    emailVerifyFailuresRemaining--
                    SimpleResponse(400, "", """{"message":"Expired"}""", emptyMap(), url)
                } else {
                    SimpleResponse(200, "", "{}", emptyMap(), url)
                }
            }

            url.contains("/customers/merchantLoyaltyCode") -> {
                val merchantId =
                    body?.let {
                        BitesCore.json
                            .parseToJsonElement(it)
                            .jsonObject["merchantId"]
                            ?.jsonPrimitive
                            ?.intOrNull
                    } ?: 1
                merchantRewards[merchantId] = MerchantRewards(merchantId = merchantId, balance = 500)
                SimpleResponse(200, "", "{}", emptyMap(), url)
            }

            url.contains("/customers/deleteCustomerMerchantLoyalty") -> {
                val merchantId =
                    body?.let {
                        BitesCore.json
                            .parseToJsonElement(it)
                            .jsonObject["merchantId"]
                            ?.jsonPrimitive
                            ?.intOrNull
                    } ?: 1
                merchantRewards.remove(merchantId)
                SimpleResponse(200, "", "{}", emptyMap(), url)
            }

            else -> SimpleResponse(404, "", "{}", emptyMap(), url)
        }

    private fun handleCheckout(
        url: String,
        body: String?,
    ): SimpleResponse {
        if (checkoutFails) return SimpleResponse(500, "", """{"message":"Server error"}""", emptyMap(), url)
        val merchantId = url.substringAfter("/merchants/").substringBefore("/checkout").toIntOrNull() ?: 1
        val req = body?.let { BitesCore.json.decodeFromString(CheckoutRequest.serializer(), it) }
        if (req != null) recordedCheckoutRequests.add(req)
        val detail = merchantDetails[merchantId]
        val itemsById = detail?.items?.associateBy { it.id }.orEmpty()
        val foodTotal =
            req?.cartItems?.sumOf { line ->
                val unit = (itemsById[line.itemId]?.price ?: 999) + line.modifiers.sumOf { it.totalCents.toInt() }
                unit * line.quantity
            } ?: 999
        val isPickup = req?.isPickup == true
        val deliveryFee = if (isPickup) 0 else 299
        val serviceFee = if (req?.promoCode.equals("SAVE2", ignoreCase = true)) 0 else 150
        val dealDiscount = if (req?.dealId != null) 100 else 0
        val taxes = ((foodTotal - dealDiscount).coerceAtLeast(0) * 9 + 50) / 100
        val tips = req?.tips ?: 0
        val order =
            Order(
                id = 501,
                uuid = req?.uuid ?: "draft-order-uuid-1",
                channel = if (isPickup) "ORDER_CHANNEL_STOREFRONT_PICKUP" else "ORDER_CHANNEL_STOREFRONT_DELIVERY",
                merchant = OrderMerchant(id = merchantId, name = detail?.name ?: "Burger Barn"),
                foodTotal = (foodTotal - dealDiscount).coerceAtLeast(0),
                deliveryFee = deliveryFee,
                fees = serviceFee,
                taxes = taxes,
                tips = tips,
                promoCode = req?.promoCode,
            )
        val response =
            CheckoutResponse(
                clientSecret = checkoutClientSecret,
                order = order,
                serviceable = if (checkoutServiceable) JsonObject(emptyMap()) else JsonPrimitive(false),
            )
        return okData(url, response, CheckoutResponse.serializer())
    }

    private fun <T> okData(
        url: String,
        data: T,
        serializer: KSerializer<T>,
    ): SimpleResponse {
        val payload = BitesCore.json.encodeToString(ApiResponse.serializer(serializer), ApiResponse(data = data))
        return SimpleResponse(200, "", payload, emptyMap(), url)
    }
}

/**
 * Shared test harness for launching `:fooddelivery` cleanly offline and driving
 * Compose UI through UiAutomator without flaky selectors or leaked state.
 */
internal class FoodDeliveryE2eHarness {
    private val realTransport = BitesCore.transport

    val backend = FakeBitesBackend()

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val context: Context get() = instrumentation.targetContext
    val packageName: String get() = context.packageName
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)

    fun setUp() {
        BitesCore.transport = backend.asTransport()
        geocoderForTest = { _, _ -> 37.5 to -122.3 }
        AppInit.start(context)
        runBlocking {
            AppInit.awaitReady()
            BitesAuth.clearToken()
            AddressStore.getAll(context).forEach { AddressStore.delete(context, it.id) }
            CartStore.clear(context)
            CartStore.getAll(context)
            CheckoutDraftStore.clear(context)
        }
    }

    fun tearDown() {
        geocoderForTest = null
        BitesCore.transport = realTransport
        runBlocking {
            AppInit.awaitReady()
            BitesAuth.clearToken()
            AddressStore.getAll(context).forEach { AddressStore.delete(context, it.id) }
            CartStore.clear(context)
            CartStore.getAll(context)
            CheckoutDraftStore.clear(context)
        }
    }

    fun seedSignedIn() {
        runBlocking { AppInit.awaitReady() }
        BitesAuth.setToken(FoodDeliveryE2eFixtures.deterministicToken)
    }

    fun seedAddresses(vararg addresses: SavedAddress) {
        runBlocking {
            AddressStore.getAll(context).forEach { AddressStore.delete(context, it.id) }
            addresses.forEach { AddressStore.save(context, it) }
        }
    }

    fun seedCart(vararg items: CartItem) {
        runBlocking {
            CartStore.save(context, items.toList())
            CartStore.getAll(context)
        }
    }

    fun seedCheckoutDraft(draft: CheckoutDraft) {
        runBlocking { CheckoutDraftStore.save(context, draft) }
    }

    fun launchApp(waitForHomeTab: Boolean = true): UiDevice {
        grantAllPermissions()
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertNoPermissionGate()
        if (waitForHomeTab) waitText(HOME_TAB)
        return device
    }

    fun launchDeepLink(uri: String): UiDevice {
        grantAllPermissions()
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                .setClassName(packageName, MainActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertNoPermissionGate()
        return device
    }

    fun launchIntent(intent: Intent): UiDevice {
        grantAllPermissions()
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertNoPermissionGate()
        return device
    }

    fun assertNoPermissionGate() {
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_MS),
        )
    }

    fun grantAllPermissions() {
        grantAll(instrumentation.uiAutomation, context.packageManager, packageName)
    }

    private fun clearCache() {
        runCatching { instrumentation.uiAutomation.clearCache() }
    }

    private fun waitSelector(
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearCache()
            device.findObject(selector)?.let { return it }
            Thread.sleep(FAST_POLL_MS)
        }
        clearCache()
        return device.findObject(selector)
    }

    fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitSelector(By.text(text), timeoutMs)
        if (obj == null) {
            val visible =
                device
                    .findObjects(By.pkg(packageName))
                    .mapNotNull { it.text?.takeIf(String::isNotBlank) }
                    .distinct()
            assertNotNull("never appeared: $text (visible=$visible)", obj)
        }
        return obj!!
    }

    fun waitTextContains(
        snippet: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitSelector(By.textContains(snippet), timeoutMs)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector = if (desc == "Back") By.pkg(packageName).desc(desc) else By.desc(desc)
        val obj = waitSelector(selector, timeoutMs)
        assertNotNull("never appeared (desc): $desc", obj)
        return obj!!
    }

    fun waitGone(
        text: String,
        timeoutMs: Long = SHORT_MS,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearCache()
            if (device.findObject(By.text(text)) == null) return
            Thread.sleep(POLL_MS)
        }
        clearCache()
        assertNull("expected text to disappear: $text", device.findObject(By.text(text)))
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        repeat(maxSwipes) {
            clearCache()
            device.findObject(By.text(text))?.let { return it }
            swipeDownList()
        }
        return waitText(text, SHORT_MS)
    }

    fun scrollToTextContains(
        snippet: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        repeat(maxSwipes) {
            clearCache()
            device.findObject(By.textContains(snippet))?.let { return it }
            swipeDownList()
        }
        return waitTextContains(snippet, SHORT_MS)
    }

    fun scrollToDesc(
        desc: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        val selector = if (desc == "Back") By.pkg(packageName).desc(desc) else By.desc(desc)
        repeat(maxSwipes) {
            clearCache()
            device.findObject(selector)?.let { return it }
            swipeDownList()
        }
        return waitDesc(desc, SHORT_MS)
    }

    fun scrollToTop(swipes: Int = 4) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.25).toInt()
        val endY = (device.displayHeight * 0.80).toInt()
        repeat(swipes) {
            device.swipe(x, startY, x, endY, 15)
            Thread.sleep(150)
        }
    }

    fun clickTab(label: String) {
        waitText(label)
        val candidates = device.findObjects(By.clickable(true).hasDescendant(By.text(label)))
        val bottomThreshold = (device.displayHeight * 0.80).toInt()
        val target =
            candidates.firstOrNull { it.visibleBounds.bottom >= bottomThreshold }
                ?: candidates.maxByOrNull { it.visibleBounds.bottom }
        if (target != null) {
            target.click()
        } else {
            val all = device.findObjects(By.text(label))
            val fallback = all.maxByOrNull { it.visibleBounds.bottom } ?: waitText(label)
            val bounds = fallback.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        Thread.sleep(SETTLE_MS)
    }

    fun clickText(text: String) {
        val obj = scrollToText(text)
        clearCache()
        val clickable = device.findObject(By.clickable(true).hasDescendant(By.text(text)))
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        Thread.sleep(SETTLE_MS)
    }

    fun clickClickableText(
        text: String,
        pickLast: Boolean = false,
    ) {
        scrollToText(text)
        clearCache()
        val matches = device.findObjects(By.clickable(true).hasDescendant(By.text(text)))
        assertNotNull("no clickable target for: $text", matches.firstOrNull())
        val target = if (pickLast) matches.last() else matches.first()
        target.click()
        Thread.sleep(SETTLE_MS)
    }

    fun clickDesc(desc: String) {
        val obj = scrollToDesc(desc)
        obj.click()
        Thread.sleep(SETTLE_MS)
    }

    fun enterTextByLabel(
        label: String,
        value: String,
    ) {
        val direct = findEditTextForLabel(label)
        direct.text = value
        Thread.sleep(SHORT_SETTLE_MS)
    }

    fun findEditTextForLabel(label: String): UiObject2 {
        repeat(8) {
            clearCache()
            val direct =
                device.findObject(By.clazz(EDIT_TEXT_CLASS).hasDescendant(By.text(label)))
                    ?: device.findObject(By.clazz(EDIT_TEXT_CLASS).text(label))
            if (direct != null) return direct
            val labelObj = device.findObject(By.text(label))
            if (labelObj != null) {
                val edits = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
                val labelBounds = labelObj.visibleBounds
                val containing =
                    edits.firstOrNull { it.visibleBounds.contains(labelBounds) }
                        ?: edits.minByOrNull {
                            kotlin.math.abs(it.visibleBounds.centerY() - labelBounds.centerY()) +
                                kotlin.math.abs(it.visibleBounds.centerX() - labelBounds.centerX())
                        }
                if (containing != null) return containing
            }
            swipeDownList()
        }
        throw AssertionError("EditText never appeared for label: $label")
    }

    fun findTopSearchField(): UiObject2 {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearCache()
            val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
            if (fields.isNotEmpty()) return fields.minBy { it.visibleBounds.top }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("search EditText never appeared")
    }

    private fun swipeDownList() {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.72).toInt()
        val endY = (device.displayHeight * 0.25).toInt()
        device.swipe(x, startY, x, endY, 18)
        Thread.sleep(SHORT_SETTLE_MS)
    }

    private fun grantAll(
        uiAutomation: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val POLL_MS = 1_500L
        const val FAST_POLL_MS = 200L
        const val SETTLE_MS = 500L
        const val SHORT_SETTLE_MS = 250L
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val HOME_TAB = "Home"
        const val CART_TAB = "Cart"
        const val DEALS_TAB = "Deals"
        const val ORDERS_TAB = "Orders"
        const val ACCOUNT_TAB = "Account"
        private val SPECIAL_ACCESS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
