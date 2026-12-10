package com.vayunmathur.travel.platform

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.data.FrequentFlyer
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.data.TravelRepository
import com.vayunmathur.travel.network.SeatElementDto
import com.vayunmathur.travel.network.ServiceDto
import com.vayunmathur.travel.network.StayGuestInputDto
import com.vayunmathur.travel.network.TravelRaw
import com.vayunmathur.travel.network.TripDto
import com.vayunmathur.travel.network.travelTransport
import com.vayunmathur.travel.ui.formatInstantTime
import com.vayunmathur.travel.ui.formatMoney
import com.vayunmathur.travel.ui.sumExtrasTotal
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class TravelBugAuditTest {

    private class FakeRepo(ctx: android.content.Context) : TravelRepository(ctx) {
        val trips = MutableStateFlow<List<BookedTrip>>(emptyList())
        override fun observeRecent(limit: Int): Flow<List<RecentSearch>> = MutableStateFlow(emptyList())
        override fun observeBookedTrips(): Flow<List<BookedTrip>> = trips
        override fun observeFrequentFlyers(): Flow<List<FrequentFlyer>> = MutableStateFlow(emptyList())
        override fun observeCustomers(): Flow<List<Customer>> = MutableStateFlow(emptyList())
        override suspend fun getAllFrequentFlyers(): List<FrequentFlyer> = emptyList()
        override suspend fun getAllBookedTrips(): List<BookedTrip> = trips.value
        override suspend fun getBookedTrip(orderId: String): BookedTrip? = trips.value.find { it.orderId == orderId }
        override suspend fun insertRecent(value: RecentSearch) {}
        override suspend fun clearRecent() {}
        override suspend fun trimRecent(keep: Int) {}
        override suspend fun upsertBookedTrip(value: BookedTrip) {
            trips.value = trips.value.filter { it.orderId != value.orderId } + value
        }
    }

    private lateinit var repo: FakeRepo

    @BeforeTest
    fun setUp() {
        repo = FakeRepo(ApplicationProvider.getApplicationContext())
        travelTransport = null
    }

    @AfterTest
    fun tearDown() {
        travelTransport = null
    }

    private fun vm(): TravelViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return TravelViewModel(ctx as android.app.Application, repo)
    }

    private fun idle() {
        repeat(5) { ShadowLooper.idleMainLooper() }
    }

    @Test
    fun formatMoney_handlesNegativeLargeAndNonFinite() {
        assertEquals("-$50", formatMoney("-50.00", "USD"))
        assertEquals("-$12.34", formatMoney("-12.34", "USD"))
        assertEquals("IDR 3000000000", formatMoney("3000000000", "IDR"))
        assertEquals("USD NaN", formatMoney("NaN", "USD"))
        assertEquals("USD Infinity", formatMoney("Infinity", "USD"))
    }

    @Test
    fun sumExtrasTotal_avoidsFloatingPointDrift() {
        val services = listOf(
            ServiceDto(id = "bag_1", totalAmount = "10.10"),
            ServiceDto(id = "ext_1", totalAmount = "20.20"),
        )
        val seats = mapOf("seg|p1" to SeatElementDto(totalAmount = "0.70"))
        val total = sumExtrasTotal(services, mapOf("bag_1" to 1L), mapOf("ext_1" to 1L), seats)
        assertEquals("$31", formatMoney(total.toPlainString(), "USD"))
    }

    @Test
    fun formatInstantTime_convertsUtcToTargetZone() {
        val formatted = formatInstantTime(
            iso = "2026-09-01T18:30:00Z",
            is24Hour = true,
            zone = TimeZone.of("America/Los_Angeles"),
        )
        assertEquals("11:30", formatted)
    }

    @Test
    fun startCheckout_missingDetails_doesNotLeaveCheckoutLoading() {
        travelTransport = { _, url, _ ->
            if (url.contains("/checkout")) {
                TravelRaw(422, """{"message":"Missing passport","missingFields":["passport"]}""")
            } else {
                TravelRaw(404, """{"message":"not found"}""")
            }
        }
        val v = vm()
        v.currentTrip = TripDto(tripId = "trip_1", status = "created")
        v.startCheckout()
        idle()
        assertTrue(v.booking.value is BookingState.MissingDetails)
        assertTrue(v.checkout.value is CheckoutState.Error, "checkout=${v.checkout.value}")
    }

    @Test
    fun recheckoutForStoredTrip_worksWithoutActiveBookedTripsSubscriber() {
        repo.trips.value = listOf(
            BookedTrip(
                orderId = "ord_1",
                bookingReference = "",
                route = "SFO → JFK",
                departDate = "2027-06-24",
                amount = "250.00",
                currency = "USD",
                status = "pending_payment",
                tripId = "trip_1",
                checkoutExpiresAt = "2999-01-01T00:00:00Z",
            )
        )
        travelTransport = { _, url, _ ->
            if (url.contains("/checkout")) {
                TravelRaw(200, """{"clientSecret":"cs_ok","publishableKey":"pk_ok","totalAmount":"260.00","currency":"USD","expiresAt":"2999-01-02T00:00:00Z"}""")
            } else {
                TravelRaw(404, """{"message":"not found"}""")
            }
        }
        val v = vm()
        v.recheckoutForStoredTrip("ord_1")
        idle()
        val ready = v.checkout.value as CheckoutState.Ready
        assertEquals("cs_ok", ready.checkout.clientSecret)
    }

    @Test
    fun searchFlights_cancelsStaleSearch() {
        val gate = CompletableDeferred<Unit>()
        travelTransport = { _, url, _ ->
            if (url.contains("SFO")) {
                gate.await()
                TravelRaw(200, """{"offerRequestId":"old","offers":[{"offerId":"old_offer","totalAmount":"999.00"}]}""")
            } else {
                TravelRaw(200, """{"offerRequestId":"new","offers":[{"offerId":"new_offer","totalAmount":"150.00"}]}""")
            }
        }
        val v = vm()
        v.searchFlights(FlightQuery(slices = "SFO:JFK:2027-06-24"))
        v.searchFlights(FlightQuery(slices = "LAX:JFK:2027-06-24"))
        idle()
        gate.complete(Unit)
        idle()
        assertEquals("new", v.flights.value.offerRequestId)
        assertEquals("new_offer", v.flights.value.allOffers.single().offerId)
    }

    @Test
    fun bookStay_fetchesQuoteOnDemandIfInitialQuoteFailed() {
        var quoteCalls = 0
        travelTransport = { _, url, _ ->
            when {
                url.contains("/stays/quote") -> {
                    quoteCalls++
                    if (quoteCalls == 1) TravelRaw(500, """{"message":"transient"}""")
                    else TravelRaw(200, """{"id":"quote_retry","totalAmount":"190.00","totalCurrency":"USD"}""")
                }
                url.contains("/stays/bookings") ->
                    TravelRaw(200, """{"id":"stay_1","reference":"REF1","status":"pending_payment","accommodationName":"Hotel","totalAmount":"190.00","totalCurrency":"USD","clientSecret":"cs","publishableKey":"pk"}""")
                url.contains("/trips/stay_1") ->
                    TravelRaw(200, """{"tripId":"stay_1","status":"pending_payment","totalAmount":"0","currency":"USD"}""")
                else -> TravelRaw(404, """{"message":"not found"}""")
            }
        }
        val v = vm()
        v.selectStayRate("rate_1")
        idle()
        v.bookStay(StayGuestInputDto(givenName = "Jane", familyName = "Doe"), "jane@example.com", "555")
        idle()
        assertTrue(v.stayBooking.value is StayBookingState.Success, "state=${v.stayBooking.value}")
        // Stored stay amount must not be wiped to "0" by TripDto poll.
        assertEquals("190.00", repo.trips.value.single().amount)
    }

    @Test
    fun pollTrip_backgroundTripDoesNotClobberActiveTripPollState() {
        repo.trips.value = listOf(
            BookedTrip(orderId = "trip_bg", bookingReference = "", route = "A → B", departDate = "2027-06-24", amount = "100", currency = "USD", status = "processing", tripId = "trip_bg"),
        )
        travelTransport = { _, url, _ ->
            if (url.contains("trip_bg")) {
                TravelRaw(200, """{"tripId":"trip_bg","status":"confirmed","bookingReference":"BG1","totalAmount":"100","currency":"USD"}""")
            } else {
                TravelRaw(404, """{"message":"not found"}""")
            }
        }
        val v = vm()
        v.currentTrip = TripDto(tripId = "trip_active", status = "confirmed", bookingReference = "ACT1")
        v.tripPollMutable.value = TripPollState.Done(v.currentTrip!!)
        v.pollTrip("trip_bg")
        idle()
        assertEquals("trip_active", v.currentTrip?.tripId)
        assertEquals("trip_active", (v.tripPoll.value as TripPollState.Done).trip.tripId)
        assertEquals("BG1", repo.trips.value.single().bookingReference)
    }

    @Test
    fun confirmPaidTrip_deduplicatesInFlightCalls() {
        val gate = CompletableDeferred<Unit>()
        var confirmCount = 0
        travelTransport = { _, url, _ ->
            when {
                url.contains("/confirm") -> {
                    confirmCount++
                    gate.await()
                    TravelRaw(200, """{"tripId":"trip_1","status":"confirmed","bookingReference":"OK1","totalAmount":"250","currency":"USD"}""")
                }
                url.contains("/trips/trip_1") ->
                    TravelRaw(200, """{"tripId":"trip_1","status":"confirmed","bookingReference":"OK1","totalAmount":"250","currency":"USD"}""")
                else -> TravelRaw(404, """{"message":"not found"}""")
            }
        }
        val v = vm()
        v.confirmPaidTrip("trip_1")
        v.confirmPaidTrip("trip_1")
        gate.complete(Unit)
        idle()
        assertEquals(1, confirmCount)
    }

    @Test
    fun confirmChange_withCheckoutUrl_updatesStoredAmountOnConfirm() {
        repo.trips.value = listOf(
            BookedTrip(orderId = "ord_1", bookingReference = "ABC123", route = "SFO → JFK", departDate = "2027-06-24", amount = "250.00", currency = "USD", lastName = "Doe", tripId = "trip_1"),
        )
        travelTransport = { _, url, _ ->
            when {
                url.contains("/price") -> TravelRaw(200, """{"outcome":"pay","amount":"50.00","currency":"USD","newFareAmount":"300.00"}""")
                url.contains("/confirm") -> TravelRaw(200, """{"orderId":"ord_1","status":"processing","checkoutUrl":"https://pay.example/c"}""")
                url.contains("/changes/status") -> TravelRaw(200, """{"orderId":"ord_1","status":"confirmed"}""")
                else -> TravelRaw(404, """{"message":"not found"}""")
            }
        }
        val v = vm()
        v.priceChange("ord_1", "chg_1")
        idle()
        v.confirmChange("ord_1", "chg_1")
        idle()
        assertTrue(v.change.value.done)
        assertEquals("300.00", repo.trips.value.single().amount)
    }
}
