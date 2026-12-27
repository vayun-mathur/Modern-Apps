package com.vayunmathur.travel.ui

import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.data.FrequentFlyer
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.data.TRIP_STATUS_CANCELLED
import com.vayunmathur.travel.data.TRIP_STATUS_CONFIRMED
import com.vayunmathur.travel.data.TRIP_STATUS_PENDING_PAYMENT
import com.vayunmathur.travel.data.TRIP_TYPE_FLIGHT
import com.vayunmathur.travel.data.TRIP_TYPE_STAY
import com.vayunmathur.travel.data.Vertical
import com.vayunmathur.travel.network.TravelRaw
import com.vayunmathur.travel.network.travelTransport

/**
 * Deterministic Room entities and offline `travelTransport` installers for
 * `:travel` E2E tests. Every date and timestamp is a named constant.
 */
object TravelE2eFixtures {
    const val FIXED_CREATED_AT = 1_760_000_000_000L
    const val FUTURE_EXPIRY_ISO = "2099-01-01T00:00:00Z"
    const val EXPIRED_ISO = "2020-01-01T00:00:00Z"

    fun confirmedFlightTrip(
        orderId: String = "ord_flt_1",
        bookingReference: String = "REF884",
        route: String = "LHR → JFK",
        departDate: String = "2027-06-15",
        amount: String = "420.00",
        createdAt: Long = FIXED_CREATED_AT + 4_000L,
    ) = BookedTrip(
        orderId = orderId,
        bookingReference = bookingReference,
        route = route,
        departDate = departDate,
        amount = amount,
        currency = "USD",
        passengersJson = """[{"givenName":"Alex","familyName":"Morgan"}]""",
        status = TRIP_STATUS_CONFIRMED,
        type = TRIP_TYPE_FLIGHT,
        awaitingPayment = false,
        tripId = orderId,
        lastName = "Morgan",
        createdAt = createdAt,
    )

    fun confirmedStayTrip(
        orderId: String = "ord_stay_1",
        bookingReference: String = "STAY77",
        route: String = "Hotel Lumiere",
        departDate: String = "2027-07-10",
        amount: String = "185.00",
        createdAt: Long = FIXED_CREATED_AT + 3_000L,
    ) = BookedTrip(
        orderId = orderId,
        bookingReference = bookingReference,
        route = route,
        departDate = departDate,
        amount = amount,
        currency = "USD",
        passengersJson = """[{"givenName":"Alex","familyName":"Morgan"}]""",
        status = TRIP_STATUS_CONFIRMED,
        type = TRIP_TYPE_STAY,
        awaitingPayment = false,
        tripId = orderId,
        lastName = "Morgan",
        createdAt = createdAt,
    )

    fun pendingFlightTrip(
        orderId: String = "ord_pend_1",
        route: String = "SFO → NRT",
        expired: Boolean = false,
        createdAt: Long = FIXED_CREATED_AT + 2_000L,
    ) = BookedTrip(
        orderId = orderId,
        bookingReference = "",
        route = route,
        departDate = "2027-08-05",
        amount = "690.00",
        currency = "USD",
        status = TRIP_STATUS_PENDING_PAYMENT,
        type = TRIP_TYPE_FLIGHT,
        awaitingPayment = true,
        tripId = orderId,
        checkoutExpiresAt = if (expired) EXPIRED_ISO else FUTURE_EXPIRY_ISO,
        lastName = "Morgan",
        createdAt = createdAt,
    )

    fun cancelledFlightTrip(
        orderId: String = "ord_can_1",
        bookingReference: String = "CAN101",
        route: String = "BOS → ORD",
        createdAt: Long = FIXED_CREATED_AT + 1_000L,
    ) = BookedTrip(
        orderId = orderId,
        bookingReference = bookingReference,
        route = route,
        departDate = "2027-09-12",
        amount = "210.00",
        currency = "USD",
        status = TRIP_STATUS_CANCELLED,
        type = TRIP_TYPE_FLIGHT,
        awaitingPayment = false,
        tripId = orderId,
        lastName = "Morgan",
        createdAt = createdAt,
    )

    fun sampleCustomer() =
        Customer(
            id = "cust_e2e_1",
            email = "alex@example.com",
            givenName = "Alex",
            familyName = "Morgan",
            phoneNumber = "+14155550123",
        )

    fun sampleFrequentFlyer() =
        FrequentFlyer(
            airlineIata = "UA",
            accountNumber = "UA99887766",
            airlineName = "United Airlines",
        )

    fun sampleFlightRecent() =
        RecentSearch(
            vertical = Vertical.FLIGHTS.name,
            label = "SFO → JFK · Jun 15",
            origin = "SFO",
            destination = "JFK",
            depart = "2027-06-15",
            adults = 1,
            cabin = "economy",
            maxConnections = 2,
            createdAt = FIXED_CREATED_AT + 2_000L,
        )

    fun sampleStayRecent() =
        RecentSearch(
            vertical = "STAYS",
            label = "Paris · Jul 10–Jul 14",
            origin = "Paris",
            depart = "2027-07-10",
            returnDate = "2027-07-14",
            adults = 2,
            rooms = 1,
            latitude = 48.8566,
            longitude = 2.3522,
            createdAt = FIXED_CREATED_AT + 1_000L,
        )

    /** Offline transport returning empty search results without touching the network. */
    fun installEmptyTransport() {
        travelTransport = { _, url, _ ->
            when {
                url.contains("/api/travel/flights") ->
                    TravelRaw(200, """{"offerRequestId":"req_empty","offers":[]}""")
                url.contains("/api/stays/search") ->
                    TravelRaw(200, """[]""")
                else ->
                    TravelRaw(404, """{"message":"Not found"}""")
            }
        }
    }

    /** Offline transport serving deterministic flight, stay, and order-servicing flows. */
    fun installFullTransport(priceChanged: Boolean = false) {
        travelTransport = { method, url, _ ->
            when {
                url.contains("/api/travel/flights") -> {
                    val isRoundTrip = url.contains("%2C") || url.contains(",")
                    TravelRaw(
                        200,
                        if (isRoundTrip) TravelE2ePayloads.ROUND_TRIP_OFFERS else TravelE2ePayloads.ONE_WAY_OFFERS,
                    )
                }
                url.contains("/api/travel/offer?id=off_rt_flex") ->
                    TravelRaw(200, TravelE2ePayloads.RT_OFFER_FLEX)
                url.contains("/api/travel/offer?id=off_ba_1") ->
                    TravelRaw(200, TravelE2ePayloads.ONE_WAY_BA_OFFER)
                url.contains("/api/travel/offer") ->
                    TravelRaw(200, TravelE2ePayloads.ONE_WAY_AS_OFFER)
                method == "POST" && url.endsWith("/api/travel/trips") ->
                    TravelRaw(
                        200,
                        """{"tripId":"trip_e2e_1","status":"draft","totalAmount":"250.00","currency":"USD"}""",
                    )
                method == "GET" && url.contains("/ancillaries") ->
                    TravelRaw(200, TravelE2ePayloads.ANCILLARIES)
                method == "POST" && url.contains("/ancillaries") ->
                    TravelRaw(200, """{"totalAmount":"318.00","currency":"USD"}""")
                method == "POST" && url.contains("/checkout") ->
                    TravelRaw(
                        200,
                        if (priceChanged) TravelE2ePayloads.CHECKOUT_CHANGED else TravelE2ePayloads.CHECKOUT_OK,
                    )
                method == "GET" && url.contains("/api/travel/trips/ord_pend_") -> {
                    val tripId = url.substringAfterLast("/trips/").substringBefore("?")
                    TravelRaw(
                        200,
                        """{"tripId":"$tripId","status":"pending_payment","totalAmount":"690.00","currency":"USD"}""",
                    )
                }
                method == "GET" && url.contains("/api/travel/trips/ord_stay_") -> {
                    val tripId = url.substringAfterLast("/trips/").substringBefore("?")
                    TravelRaw(
                        200,
                        """{"tripId":"$tripId","status":"confirmed","bookingReference":"STAY77","totalAmount":"185.00","currency":"USD"}""",
                    )
                }
                method == "GET" && url.contains("/api/travel/trips/") -> {
                    val tripId = url.substringAfterLast("/trips/").substringBefore("?")
                    TravelRaw(
                        200,
                        """{"tripId":"$tripId","status":"confirmed","bookingReference":"REF884","totalAmount":"420.00","currency":"USD"}""",
                    )
                }
                method == "POST" && url.contains("/cancel?") ->
                    TravelRaw(200, TravelE2ePayloads.CANCEL_PREVIEW)
                method == "POST" && url.contains("/cancellations/") && url.endsWith("/confirm") ->
                    TravelRaw(200, TravelE2ePayloads.CANCEL_CONFIRMED)
                method == "POST" && url.contains("/changes?") ->
                    TravelRaw(200, TravelE2ePayloads.CHANGE_OFFERS)
                method == "POST" && url.contains("/changes/") && url.contains("/price") ->
                    TravelRaw(200, TravelE2ePayloads.CHANGE_PRICE)
                method == "POST" && url.contains("/changes/") && url.contains("/confirm") ->
                    TravelRaw(200, """{"orderId":"ord_flt_1","status":"confirmed"}""")
                method == "GET" && url.contains("/api/travel/bookings/") ->
                    TravelRaw(200, TravelE2ePayloads.ORDER_DETAIL)
                url.contains("/api/stays/search") ->
                    TravelRaw(200, TravelE2ePayloads.STAY_RESULTS)
                url.contains("/api/stays/rates") ->
                    TravelRaw(200, TravelE2ePayloads.STAY_RATES)
                method == "POST" && url.contains("/api/stays/quote") ->
                    TravelRaw(200, """{"id":"sq_e2e_1","totalAmount":"185.00","totalCurrency":"USD"}""")
                else ->
                    TravelRaw(404, """{"message":"Unhandled test endpoint: $method $url"}""")
            }
        }
    }
}
