package com.vayunmathur.fooddelivery.intents

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.fooddelivery.MainActivity
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.OrderStore
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.FoodBackend
import com.vayunmathur.fooddelivery.network.FoodCheckoutSession
import com.vayunmathur.fooddelivery.network.FoodCheckoutSessionRequest
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodDishModifiersResponse
import com.vayunmathur.fooddelivery.network.FoodEstablishmentMenuResponse
import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.fooddelivery.network.FoodMenuCategory
import com.vayunmathur.fooddelivery.network.FoodModifierGroup
import com.vayunmathur.fooddelivery.network.FoodModifierOption
import com.vayunmathur.fooddelivery.network.FoodOrderStatus
import com.vayunmathur.fooddelivery.network.FoodOrderStatusItem
import com.vayunmathur.fooddelivery.network.FoodSearchRequest
import com.vayunmathur.fooddelivery.network.FoodSearchResponse
import com.vayunmathur.fooddelivery.network.foodBackendForTest
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.fooddelivery.platform.isCheckoutDeepLink
import com.vayunmathur.fooddelivery.platform.restaurantIdOrNull
import com.vayunmathur.library.intents.fooddelivery.FindRestaurants
import com.vayunmathur.library.intents.fooddelivery.GetCart
import com.vayunmathur.library.intents.fooddelivery.GetMenu
import com.vayunmathur.library.intents.fooddelivery.GetOrders
import com.vayunmathur.library.intents.fooddelivery.OrderLookupRequest
import com.vayunmathur.library.intents.fooddelivery.PrepareOrder
import com.vayunmathur.library.intents.fooddelivery.SetCart
import com.vayunmathur.library.intents.fooddelivery.SetCartItem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AssistantIntentsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private var checkoutCalled = false

    private val joes =
        FoodEstablishmentSummary(
            id = "7",
            provider = "ucp",
            name = "Joe's Cafe",
            cuisine = "burgers, cafe",
            lat = 37.0,
            lng = -122.0,
            isOpen = true,
        )
    private val sushi =
        FoodEstablishmentSummary(
            id = "8",
            provider = "ucp",
            name = "Sushi Place",
            cuisine = "sushi",
            lat = 37.01,
            lng = -122.0,
            isOpen = true,
        )

    private val burgerDish =
        FoodDish(
            id = "10",
            title = "Burger",
            priceCents = 1_000L,
            hasModifiers = true,
            available = true,
            modifierGroups =
                listOf(
                    FoodModifierGroup(
                        id = "1",
                        title = "Size",
                        minSelect = 1,
                        maxSelect = 1,
                        required = true,
                        options =
                            listOf(
                                FoodModifierOption("101", "Small", 0L),
                                FoodModifierOption("102", "Large", 200L),
                            ),
                    ),
                    FoodModifierGroup(
                        id = "2",
                        title = "Extras",
                        minSelect = 0,
                        maxSelect = 2,
                        required = false,
                        options =
                            listOf(
                                FoodModifierOption("201", "Cheese", 100L),
                                FoodModifierOption("202", "Bacon", 150L),
                                FoodModifierOption("203", "Avocado", 120L),
                            ),
                    ),
                ),
        )

    private val fakeBackend =
        object : FoodBackend {
            override suspend fun search(request: FoodSearchRequest): Result<FoodSearchResponse> =
                Result.success(FoodSearchResponse(establishments = listOf(joes, sushi)))

            override suspend fun getEstablishment(id: String): Result<FoodEstablishmentMenuResponse> =
                when (id) {
                    "7" ->
                        Result.success(
                            FoodEstablishmentMenuResponse(
                                establishment = joes,
                                categories =
                                    listOf(
                                        FoodMenuCategory(
                                            id = "1",
                                            title = "Mains",
                                            dishes =
                                                listOf(
                                                    burgerDish,
                                                    FoodDish("11", "Salad", priceCents = 800L, available = true),
                                                    FoodDish(
                                                        "12",
                                                        "Sold Out Soup",
                                                        priceCents = 600L,
                                                        available = false,
                                                    ),
                                                ),
                                        ),
                                    ),
                            ),
                        )
                    "8" ->
                        Result.success(
                            FoodEstablishmentMenuResponse(
                                establishment = sushi,
                                categories =
                                    listOf(
                                        FoodMenuCategory(
                                            id = "2",
                                            title = "Rolls",
                                            dishes =
                                                listOf(
                                                    FoodDish("20", "Roll", priceCents = 1_200L, available = true),
                                                ),
                                        ),
                                    ),
                            ),
                        )
                    else -> Result.failure(IllegalArgumentException("Not found"))
                }

            override suspend fun getDishModifiers(
                establishmentId: String,
                dishId: String,
            ): Result<FoodDishModifiersResponse> = Result.success(FoodDishModifiersResponse(dishId = dishId))

            override suspend fun createCheckoutSession(
                request: FoodCheckoutSessionRequest,
            ): Result<FoodCheckoutSession> {
                checkoutCalled = true
                return Result.failure(IllegalStateException("Assistant must never call checkout"))
            }

            override suspend fun getOrderStatus(sessionId: String): Result<FoodOrderStatus> =
                Result.failure(IllegalStateException("Unused"))
        }

    @Before
    fun setUp() =
        runBlocking {
            checkoutCalled = false
            foodBackendForTest = fakeBackend
            foodAssistantBackendForTest = null
            AppInit.start(ctx)
            CartStore.saveNow(ctx, emptyList())
            OrderStore.clear(ctx)
        }

    @After
    fun tearDown() {
        foodBackendForTest = null
        foodAssistantBackendForTest = null
    }

    private fun <T : com.vayunmathur.library.util.AssistantIntent<*, *>> activity(type: Class<T>): T =
        Robolectric.buildActivity(type).create().get()

    @Test
    fun findRestaurantsAndOrderLookupWorkOverFoodBackend() =
        runBlocking {
            val intent = activity(FindRestaurantsIntent::class.java)
            val all = intent.performCalculation(FindRestaurants(lat = 37.0, lng = -122.0))
            assertEquals(listOf(7, 8), all.map { it.id })
            val filtered = intent.performCalculation(FindRestaurants(query = "sushi", lat = 37.0, lng = -122.0))
            assertEquals(listOf(8), filtered.map { it.id })

            val lookup = activity(OrderLookupIntent::class.java)
            val found = lookup.performCalculation(OrderLookupRequest(name = "Joe's Cafe", lat = 37.0, lng = -122.0))
            assertTrue(found.available)
            assertEquals(7, found.merchantId)
            assertEquals("fooddelivery://restaurant/7", found.deepLink)
        }

    @Test
    fun getMenuSetCartPrepareOrderAndGetOrdersWorkEndToEnd() =
        runBlocking {
            val menu = activity(GetMenuIntent::class.java).performCalculation(GetMenu(merchantId = 7))
            assertNull(menu.error)
            assertEquals("Joe's Cafe", menu.merchantName)
            assertEquals(listOf(10, 11, 12), menu.categories.single().itemIds)
            assertFalse(menu.items.first { it.id == 12 }.available)
            assertEquals(
                ERROR_INVALID_MERCHANT,
                activity(GetMenuIntent::class.java).performCalculation(GetMenu(0)).error,
            )

            val setResult =
                activity(SetCartIntent::class.java).performCalculation(
                    SetCart(7, listOf(SetCartItem(itemId = 10, qty = 2, modifierIds = listOf(102, 201)))),
                )
            assertNull(setResult.error)
            assertEquals(2_600, setResult.totalCents)

            // Invalid write leaves previous cart untouched.
            val bad =
                activity(SetCartIntent::class.java).performCalculation(
                    SetCart(7, listOf(SetCartItem(itemId = 10, qty = 1))),
                )
            assertEquals(ERROR_MODIFIER_REQUIRED, bad.error)
            val cart = activity(GetCartIntent::class.java).performCalculation(GetCart())
            assertEquals(2_600, cart.totalCents)

            AddressStore.save(ctx, SavedAddress(id = "addr1", addressStreet = "1 Main St"))
            val summary =
                activity(PrepareOrderIntent::class.java).performCalculation(
                    PrepareOrder(merchantId = 7, isPickup = true, addressId = "addr1", tipCents = 300),
                )
            assertNull(summary.error)
            assertEquals(2_900, summary.totalCents)
            assertEquals("fooddelivery://checkout", summary.checkoutDeepLink)
            assertFalse(checkoutCalled)

            OrderStore.upsert(
                ctx,
                FoodOrderRecord(
                    sessionId = "sess-9",
                    orderId = "9",
                    establishmentId = "7",
                    establishmentName = "Joe's Cafe",
                    status = "delivered",
                    totalCents = 1_380L,
                    items = listOf(FoodOrderStatusItem("Burger", 1)),
                ),
            )
            val orders = activity(GetOrdersIntent::class.java).performCalculation(GetOrders())
            assertEquals(1, orders.size)
            assertEquals("Joe's Cafe", orders.single().merchantName)
            assertTrue(orders.single().isDone)
        }

    @Test
    fun deepLinksParseRestaurantAndCheckoutOnly() {
        fun intent(uri: String?) =
            Intent(ctx, MainActivity::class.java).apply {
                if (uri != null) data = Uri.parse(uri)
            }
        assertTrue(intent("fooddelivery://checkout").isCheckoutDeepLink())
        assertEquals("est-taqueria", intent("fooddelivery://restaurant/est-taqueria").restaurantIdOrNull())
        assertNull(intent("https://example.com/restaurant/7").restaurantIdOrNull())
        assertFalse(intent("fooddelivery://restaurant/7").isCheckoutDeepLink())
        assertEquals(FindRestaurants(), Json.decodeFromString(FindRestaurants.serializer(), "{}"))
    }
}
