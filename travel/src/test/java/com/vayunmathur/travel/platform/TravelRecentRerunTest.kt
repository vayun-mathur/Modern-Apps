package com.vayunmathur.travel.platform

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.data.FrequentFlyer
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.data.TravelRepository
import com.vayunmathur.travel.network.TravelRaw
import com.vayunmathur.travel.network.travelTransport
import com.vayunmathur.travel.ui.routeForRecent
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Regression: a recent search must re-run the query it was recorded from.
 * Before the fix the recent stored only adults + cabin (flights) / adults
 * (stays), and the re-run hard-coded the rest, so a search for
 * 1 adult + a child aged 5 + a lap infant re-ran as one adult, and a
 * 2-room stay re-ran as 1 room — different travellers, rooms and prices
 * from the search the chip labels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TravelRecentRerunTest {

    private class FakeRepo(ctx: android.content.Context) : TravelRepository(ctx) {
        val inserted = mutableListOf<RecentSearch>()
        override fun observeRecent(limit: Int): Flow<List<RecentSearch>> = MutableStateFlow(emptyList())
        override fun observeBookedTrips(): Flow<List<BookedTrip>> = MutableStateFlow(emptyList())
        override fun observeFrequentFlyers(): Flow<List<FrequentFlyer>> = MutableStateFlow(emptyList())
        override fun observeCustomers(): Flow<List<Customer>> = MutableStateFlow(emptyList())
        override suspend fun getAllFrequentFlyers(): List<FrequentFlyer> = emptyList()
        override suspend fun insertRecent(value: RecentSearch) { inserted += value }
        override suspend fun clearRecent() {}
        override suspend fun trimRecent(keep: Int) {}
    }

    private lateinit var repo: FakeRepo

    private val offerJson = """{"offerId":"off_1","itineraryId":"itin_1","totalAmount":"400.00","currency":"USD","passengerIds":["pax_1"],"passengers":[{"id":"pax_1","type":"adult"}],"slices":[{"origin":"SFO","destination":"JFK","departureAt":"2027-06-24T07:15:00","arrivalAt":"2027-06-24T15:50:00","segments":[{"carrierIata":"AS","flightNumber":"100","origin":"SFO","destination":"JFK","departureAt":"2027-06-24T07:15:00","arrivalAt":"2027-06-24T15:50:00"}]}]}"""

    @BeforeTest
    fun open() {
        repo = FakeRepo(ApplicationProvider.getApplicationContext())
        travelTransport = { _, url, _ ->
            when {
                url.contains("/stays/search") -> TravelRaw(200, "[]")
                url.contains("/flights") ->
                    TravelRaw(200, """{"offerRequestId":"req_1","offers":[$offerJson]}""")
                else -> TravelRaw(404, """{"message":"not found"}""")
            }
        }
    }

    @AfterTest fun clear() { travelTransport = null }

    private fun vm(): TravelViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return TravelViewModel(ctx as android.app.Application, repo)
    }

    private fun idle() { repeat(5) { ShadowLooper.idleMainLooper() } }

    @Test
    fun searchFlights_recordsChildrenInfantsAndConnectionCap() {
        val v = vm()
        v.searchFlights(
            FlightQuery(
                slices = "SFO:JFK:2027-06-24",
                adults = 1,
                children = "5",
                infants = 1,
                cabin = "business",
                maxConnections = 1,
            )
        )
        idle()
        val recent = repo.inserted.singleOrNull()
        assertEquals("5", recent?.children, "inserted=${repo.inserted}")
        assertEquals(1, recent?.infants, "inserted=${repo.inserted}")
        assertEquals(1, recent?.maxConnections, "inserted=${repo.inserted}")
        assertEquals("business", recent?.cabin, "inserted=${repo.inserted}")
    }

    @Test
    fun startPartialSearch_recordsChildrenInfantsAndConnectionCap() {
        val v = vm()
        v.startPartialSearch(
            FlightQuery(
                slices = "SFO:JFK:2027-06-24,JFK:SFO:2027-06-28",
                adults = 2,
                children = "7,9",
                infants = 1,
                cabin = "economy",
                maxConnections = 0,
                isRoundTrip = true,
            )
        )
        idle()
        val recent = repo.inserted.singleOrNull()
        assertEquals("7,9", recent?.children, "inserted=${repo.inserted}")
        assertEquals(1, recent?.infants, "inserted=${repo.inserted}")
        assertEquals(0, recent?.maxConnections, "inserted=${repo.inserted}")
        assertEquals("2027-06-28", recent?.returnDate, "inserted=${repo.inserted}")
    }

    @Test
    fun searchStays_recordsRoomsAndCoordinates() {
        val v = vm()
        v.searchStays("Paris", "2027-06-24", "2027-06-26", rooms = 2, adults = 3, latitude = 48.8566, longitude = 2.3522)
        idle()
        val recent = repo.inserted.singleOrNull()
        assertEquals(2, recent?.rooms, "inserted=${repo.inserted}")
        assertEquals(3, recent?.adults, "inserted=${repo.inserted}")
        assertEquals(48.8566, recent?.latitude, "inserted=${repo.inserted}")
        assertEquals(2.3522, recent?.longitude, "inserted=${repo.inserted}")
    }

    @Test
    fun routeForRecent_flightRebuildsRecordedQuery() {
        val recent = RecentSearch(
            vertical = "FLIGHTS",
            label = "SFO → JFK",
            origin = "SFO",
            destination = "JFK",
            depart = "2027-06-24",
            returnDate = "2027-06-28",
            adults = 1,
            cabin = "business",
            children = "5",
            infants = 1,
            maxConnections = 1,
        )
        assertEquals(
            Route.FlightResults(
                slices = "SFO:JFK:2027-06-24,JFK:SFO:2027-06-28",
                adults = 1,
                children = "5",
                infants = 1,
                cabin = "business",
                maxConnections = 1,
            ),
            routeForRecent(recent),
        )
    }

    @Test
    fun routeForRecent_stayRebuildsRecordedQuery() {
        val recent = RecentSearch(
            vertical = "STAYS",
            label = "Paris",
            origin = "Paris",
            depart = "2027-06-24",
            returnDate = "2027-06-26",
            adults = 3,
            rooms = 2,
            latitude = 48.8566,
            longitude = 2.3522,
        )
        assertEquals(
            Route.StayResults(
                place = "Paris",
                checkIn = "2027-06-24",
                checkOut = "2027-06-26",
                rooms = 2,
                adults = 3,
                latitude = 48.8566,
                longitude = 2.3522,
            ),
            routeForRecent(recent),
        )
    }

    @Test
    fun routeForRecent_legacyDefaultsKeepOldRerunShape() {
        // A recent written before the extra fields existed (column defaults:
        // no children/infants, no cap, 1 room, no coordinates) re-runs with
        // exactly the values it always re-ran with.
        val flight = RecentSearch(
            vertical = "FLIGHTS",
            label = "SFO → JFK",
            origin = "SFO",
            destination = "JFK",
            depart = "2027-06-24",
            adults = 1,
        )
        assertEquals(
            Route.FlightResults(
                slices = "SFO:JFK:2027-06-24",
                adults = 1,
                children = "",
                infants = 0,
                cabin = "economy",
                maxConnections = -1,
            ),
            routeForRecent(flight),
        )
        val stay = RecentSearch(
            vertical = "STAYS",
            label = "Paris",
            origin = "Paris",
            depart = "2027-06-24",
            returnDate = "2027-06-26",
            adults = 2,
        )
        val stayRoute = routeForRecent(stay) as Route.StayResults
        assertEquals(1, stayRoute.rooms)
        assertEquals(2, stayRoute.adults)
    }
}
