package com.vayunmathur.fooddelivery.network

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val SAMPLE_SEARCH_JSON =
    """
    {
      "locationDisplay": "San Francisco, CA",
      "lat": 37.7749,
      "lng": -122.4194,
      "establishments": [
        {
          "id": "17243",
          "provider": "bites",
          "name": "Bollywood Pizza",
          "cuisine": "Pizza",
          "address": "215 Fremont Street, San Francisco, CA 94105",
          "lat": 37.789,
          "lng": -122.395,
          "rating": 4.6,
          "reviewCount": 120,
          "priceLevel": "$$",
          "deliveryFeeCents": 299,
          "etaMinutesMin": 25,
          "etaMinutesMax": 40,
          "isOpen": true,
          "imageUrl": "https://api.maproj.org/food/v1/image?u=bollywood",
          "supportsDelivery": true,
          "supportsPickup": true
        }
      ]
    }
    """.trimIndent()

private val SAMPLE_ESTABLISHMENT_JSON =
    """
    {
      "establishment": {
        "id": "17243",
        "provider": "bites",
        "name": "Bollywood Pizza",
        "cuisine": "Pizza",
        "address": "215 Fremont Street, San Francisco, CA 94105",
        "rating": 4.6,
        "reviewCount": 120,
        "isOpen": true,
        "imageUrl": "https://api.maproj.org/food/v1/image?u=bollywood",
        "supportsDelivery": true,
        "supportsPickup": true
      },
      "categories": [
        {
          "id": "1",
          "title": "Pizzas",
          "dishes": [
            {
              "id": "101",
              "title": "Margherita Pizza",
              "description": "Fresh mozzarella & basil",
              "priceCents": 1600,
              "imageUrl": "https://api.maproj.org/food/v1/image?u=margherita",
              "hasModifiers": true,
              "available": true
            }
          ]
        }
      ]
    }
    """.trimIndent()

private val SAMPLE_MODIFIERS_JSON =
    """
    {
      "dishId": "101",
      "groups": [
        {
          "id": "10",
          "title": "Choose Size",
          "minSelect": 1,
          "maxSelect": 1,
          "required": true,
          "options": [
            {
              "id": "1001",
              "title": "12 inch",
              "priceCents": 0,
              "defaultSelected": true,
              "childGroupIds": ["20"]
            },
            {
              "id": "1002",
              "title": "16 inch",
              "priceCents": 450,
              "defaultSelected": false,
              "childGroupIds": ["20"]
            }
          ]
        },
        {
          "id": "20",
          "title": "Crust Choice",
          "minSelect": 1,
          "maxSelect": 1,
          "required": true,
          "options": [
            {
              "id": "2001",
              "title": "Thin Crust",
              "priceCents": 0,
              "defaultSelected": false,
              "childGroupIds": []
            },
            {
              "id": "2002",
              "title": "Gluten Free",
              "priceCents": 275,
              "defaultSelected": false,
              "childGroupIds": []
            }
          ]
        }
      ]
    }
    """.trimIndent()

private val SAMPLE_CHECKOUT_JSON =
    """
    {
      "sessionId": "ord-uuid-999",
      "status": "requires_escalation",
      "establishmentId": "17243",
      "establishmentName": "Bollywood Pizza",
      "fulfillmentMode": "delivery",
      "scheduledAt": null,
      "continueUrl": "https://checkout.example.com/ord-uuid-999",
      "lineItems": [
        {
          "dishId": "101",
          "title": "Margherita Pizza",
          "quantity": 2,
          "unitPriceCents": 1600,
          "totalCents": 3200,
          "modifications": [
            { "id": "1001", "title": "12 inch", "priceCents": 0, "quantity": 1 },
            { "id": "2002", "title": "Gluten Free", "priceCents": 275, "quantity": 1 }
          ],
          "note": "Well done crust"
        }
      ],
      "totals": [
        { "type": "subtotal", "displayText": "Subtotal", "amountCents": 3200 },
        { "type": "fulfillment", "displayText": "Delivery", "amountCents": 299 },
        { "type": "fee", "displayText": "Service Fee", "amountCents": 350 },
        { "type": "tax", "displayText": "Tax", "amountCents": 280 },
        { "type": "tip", "displayText": "Tip", "amountCents": 500 },
        { "type": "total", "displayText": "Total", "amountCents": 4629 }
      ]
    }
    """.trimIndent()

private val SAMPLE_ORDER_STATUS_JSON =
    """
    {
      "orderId": "ord-uuid-999",
      "label": "#42",
      "status": "preparing",
      "establishmentName": "Bollywood Pizza",
      "fulfillmentMode": "delivery",
      "eta": "6:35-6:50 PM",
      "totalCents": 4629,
      "items": [
        { "title": "Margherita Pizza", "quantity": 2 }
      ],
      "trackingUrl": "https://track.example.com/orders/ord-uuid-999"
    }
    """.trimIndent()

/**
 * Hermetic end-to-end HTTP tests for [FoodHttpBackend] against a local loopback
 * [HttpServer], exercising all 5 UCP `/food/v1/` endpoints and server error envelopes
 * with exact JSON shapes matching `location_share_server`'s `src/handlers/food/tests.rs`.
 */
class FoodBackendTest {
    private data class RecordedRequest(
        val method: String,
        val path: String,
        val body: String,
    )

    private lateinit var server: HttpServer
    private val recorded = CopyOnWriteArrayList<RecordedRequest>()
    private var handler: (HttpExchange, String) -> Pair<Int, String> = { _, _ -> 404 to "{}" }
    private var extraHeaders: Map<String, String> = emptyMap()

    @Before
    fun startServer() {
        recorded.clear()
        extraHeaders = emptyMap()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/food/v1") { exchange ->
            val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
            recorded += RecordedRequest(exchange.requestMethod, exchange.requestURI.rawPath, body)
            val (status, respBody) = handler(exchange, body)
            val bytes = respBody.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            extraHeaders.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        FoodHttpBackend.resetForTest()
        FoodHttpBackend.baseUrl = "http://127.0.0.1:${server.address.port}/food/v1"
    }

    @After
    fun stopServer() {
        FoodHttpBackend.resetForTest()
        server.stop(0)
    }

    @Test
    fun searchPostsExactContractAndDecodesServerSamplePayload() {
        runBlocking {
            handler = { _, _ -> 200 to SAMPLE_SEARCH_JSON }
            val result =
                FoodHttpBackend
                    .search(
                        FoodSearchRequest(
                            query = "pizza",
                            cuisine = "Pizza",
                            location = "San Francisco, CA",
                            dietaryOptions = listOf("vegetarian"),
                            minRating = 4.5,
                        ),
                    ).getOrThrow()

            val req = recorded.single()
            assertEquals("POST", req.method)
            assertEquals("/food/v1/search", req.path)
            val jsonBody = Json.parseToJsonElement(req.body).jsonObject
            assertEquals("pizza", jsonBody["query"]?.jsonPrimitive?.content)
            assertEquals("Pizza", jsonBody["cuisine"]?.jsonPrimitive?.content)
            assertEquals(listOf("vegetarian"), jsonBody["dietaryOptions"]?.jsonArray?.map { it.jsonPrimitive.content })

            assertEquals("San Francisco, CA", result.locationDisplay)
            val est = result.establishments.single()
            assertEquals("17243", est.id)
            assertEquals("Pizza", est.cuisine)
            assertEquals("https://api.maproj.org/food/v1/image?u=bollywood", est.imageUrl)
            assertEquals(299L, est.deliveryFeeCents)
            assertEquals("25-40 min", est.deliveryEtaText)
            assertTrue(est.supportsDelivery && est.supportsPickup)
        }
    }

    @Test
    fun getEstablishmentFetchesMenuCategoriesAndDishes() {
        runBlocking {
            handler = { _, _ -> 200 to SAMPLE_ESTABLISHMENT_JSON }
            val menu = FoodHttpBackend.getEstablishment("17243").getOrThrow()

            val req = recorded.single()
            assertEquals("GET", req.method)
            assertEquals("/food/v1/establishments/17243", req.path)
            assertEquals("Bollywood Pizza", menu.establishment.name)
            assertEquals("Pizzas", menu.categories.single().title)
            val dish =
                menu.categories
                    .single()
                    .dishes
                    .single()
            assertEquals("101", dish.id)
            assertEquals("Margherita Pizza", dish.title)
            assertEquals(1600L, dish.priceCents)
            assertTrue(dish.hasModifiers && dish.available)
        }
    }

    @Test
    fun getDishModifiersFetchesExactServerDagPayload() {
        runBlocking {
            handler = { _, _ -> 200 to SAMPLE_MODIFIERS_JSON }
            val response = FoodHttpBackend.getDishModifiers("17243", "101").getOrThrow()

            val req = recorded.single()
            assertEquals("GET", req.method)
            assertEquals("/food/v1/establishments/17243/dishes/101/modifiers", req.path)
            assertEquals("101", response.dishId)
            assertEquals(2, response.groups.size)
            assertEquals("Choose Size", response.groups[0].title)
            assertEquals(1, response.groups[0].minSelect)
            assertEquals(1, response.groups[0].maxSelect)
            assertTrue(response.groups[0].options[0].defaultSelected)
            assertEquals(listOf("20"), response.groups[0].options[0].childGroupIds)
            assertEquals(275L, response.groups[1].options[1].priceCents)
        }
    }

    @Test
    fun createCheckoutSessionPostsExactContractAndDecodesServerTotals() {
        runBlocking {
            handler = { _, _ -> 200 to SAMPLE_CHECKOUT_JSON }
            val checkoutReq =
                FoodCheckoutSessionRequest(
                    establishmentId = "17243",
                    fulfillmentMode = "delivery",
                    scheduledAt = null,
                    existingSessionId = null,
                    lineItems =
                        listOf(
                            FoodCheckoutLineItemRequest(
                                dishId = "101",
                                quantity = 2,
                                modifications =
                                    listOf(
                                        FoodModificationInput(id = "1001", quantity = 1, groupId = "10"),
                                        FoodModificationInput(id = "2002", quantity = 1, groupId = "20"),
                                    ),
                                note = "Well done crust",
                            ),
                        ),
                )
            val session = FoodHttpBackend.createCheckoutSession(checkoutReq).getOrThrow()

            val req = recorded.single()
            assertEquals("POST", req.method)
            assertEquals("/food/v1/checkout-sessions", req.path)
            val jsonBody = Json.parseToJsonElement(req.body).jsonObject
            assertEquals("17243", jsonBody["establishmentId"]?.jsonPrimitive?.content)
            assertTrue(jsonBody.containsKey("scheduledAt") && jsonBody.containsKey("existingSessionId"))
            assertEquals("ord-uuid-999", session.sessionId)
            assertEquals("Margherita Pizza", session.lineItems.single().title)
            assertEquals(3200L, session.lineItems.single().totalCents)
            assertEquals("Delivery", session.totals[1].displayText)
            assertEquals(4629L, session.totalCents)
        }
    }

    @Test
    fun getOrderStatusDecodesExactServerSamplePayload() {
        runBlocking {
            handler = { _, _ -> 200 to SAMPLE_ORDER_STATUS_JSON }
            val status = FoodHttpBackend.getOrderStatus("ord-uuid-999").getOrThrow()

            val req = recorded.single()
            assertEquals("GET", req.method)
            assertEquals("/food/v1/orders/ord-uuid-999/status", req.path)
            assertEquals("ord-uuid-999", status.orderId)
            assertEquals("#42", status.label)
            assertEquals("preparing", status.status)
            assertEquals(4629L, status.totalCents)
            assertEquals("Margherita Pizza", status.items.single().title)
            assertEquals(2, status.items.single().quantity)
        }
    }

    @Test
    fun decodesStructuredErrorEnvelopesAndRateLimits() {
        runBlocking {
            handler = { _, _ ->
                422 to
                    """{"error":{"code":"unsupported","message":"Order on site","continueUrl":"https://merchant.example.com"}}"""
            }
            val unsupported = FoodHttpBackend.getEstablishment("17243").exceptionOrNull()
            val unsupportedErr = assertIs<FoodBackendException>(unsupported).error
            assertIs<FoodError.Unsupported>(unsupportedErr)
            assertEquals("https://merchant.example.com", unsupportedErr.continueUrl)

            extraHeaders = mapOf("Retry-After" to "12")
            handler = { _, _ -> 429 to """{"error":{"code":"rate_limited","message":"Slow down"}}""" }
            val rateErr =
                assertIs<FoodBackendException>(
                    FoodHttpBackend.search(FoodSearchRequest(location = "SF")).exceptionOrNull(),
                ).error
            assertIs<FoodError.RateLimited>(rateErr)
            assertEquals(12_000L, rateErr.retryAfterMs)

            extraHeaders = emptyMap()
            handler = { _, _ -> 502 to """{"error":{"code":"rpc","message":"Store closed"}}""" }
            val rpcErr =
                assertIs<FoodBackendException>(FoodHttpBackend.getEstablishment("17243").exceptionOrNull()).error
            assertIs<FoodError.Server>(rpcErr)
            assertEquals("rpc", rpcErr.code)

            handler = { _, _ -> 503 to """{"error":{"code":"uncertain","message":"Connection dropped"}}""" }
            val uncertain =
                assertIs<FoodBackendException>(FoodHttpBackend.getOrderStatus("sess-1").exceptionOrNull()).error
            assertIs<FoodError.Transport>(uncertain)

            handler = { _, _ -> 404 to """{"error":{"code":"not_found","message":"Missing"}}""" }
            val notFound =
                assertIs<FoodBackendException>(FoodHttpBackend.getOrderStatus("sess-404").exceptionOrNull()).error
            assertIs<FoodError.Http>(notFound)
            assertEquals(404, notFound.status)

            handler = { _, _ -> 200 to "not-json" }
            val malformed =
                assertIs<FoodBackendException>(FoodHttpBackend.getEstablishment("17243").exceptionOrNull()).error
            assertIs<FoodError.Malformed>(malformed)
        }
    }

    @Test
    fun rejectsInvalidCheckoutRequestsLocallyWithoutNetworkCall() {
        runBlocking {
            val badMode =
                FoodHttpBackend.createCheckoutSession(
                    FoodCheckoutSessionRequest(
                        establishmentId = "17243",
                        fulfillmentMode = "drone",
                        lineItems = listOf(FoodCheckoutLineItemRequest(dishId = "101", quantity = 1)),
                    ),
                )
            assertTrue(badMode.isFailure)
            assertTrue(recorded.isEmpty())
        }
    }
}
