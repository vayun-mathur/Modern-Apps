package com.vayunmathur.travel.platform

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.data.FrequentFlyer
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.data.TravelRepository
import com.vayunmathur.travel.network.TravelRaw
import com.vayunmathur.travel.network.travelTransport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Regression: a round-trip search must be recorded as a round-trip recent.
 * The re-run path (`HomePage.openRecent`) rebuilds the two-leg slices only
 * when [RecentSearch.returnDate] is stored; before the fix the writer
 * hardcoded it to null and the round-trip entry point never recorded at all,
 * so the return leg was silently lost on re-run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TravelRecentSearchTest {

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

    private val roundTripOfferJson = """{"offerId":"off_rt","itineraryId":"itin_rt","totalAmount":"400.00","currency":"USD","passengerIds":["pax_1"],"passengers":[{"id":"pax_1","type":"adult"}],"slices":[{"origin":"SFO","destination":"JFK","departureAt":"2027-06-24T07:15:00","arrivalAt":"2027-06-24T15:50:00","segments":[{"carrierIata":"AS","flightNumber":"100","origin":"SFO","destination":"JFK","departureAt":"2027-06-24T07:15:00","arrivalAt":"2027-06-24T15:50:00"}]},{"origin":"JFK","destination":"SFO","departureAt":"2027-06-28T09:00:00","arrivalAt":"2027-06-28T12:30:00","segments":[{"carrierIata":"AS","flightNumber":"101","origin":"JFK","destination":"SFO","departureAt":"2027-06-28T09:00:00","arrivalAt":"2027-06-28T12:30:00"}]}]}"""

    @BeforeTest
    fun open() {
        repo = FakeRepo(ApplicationProvider.getApplicationContext())
        travelTransport = { _, url, _ ->
            if (url.contains("/flights")) {
                TravelRaw(200, """{"offerRequestId":"req_1","offers":[$roundTripOfferJson]}""")
            } else {
                TravelRaw(404, """{"message":"not found"}""")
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
    fun startPartialSearch_recordsRoundTripRecentWithReturnDate() {
        val v = vm()
        v.startPartialSearch(
            FlightQuery(
                slices = "SFO:JFK:2027-06-24,JFK:SFO:2027-06-28",
                adults = 1,
                isRoundTrip = true,
            )
        )
        idle()
        val recent = repo.inserted.singleOrNull()
        assertEquals("SFO", recent?.origin, "inserted=${repo.inserted}")
        assertEquals("JFK", recent?.destination, "inserted=${repo.inserted}")
        assertEquals("2027-06-24", recent?.depart, "inserted=${repo.inserted}")
        assertEquals("2027-06-28", recent?.returnDate, "inserted=${repo.inserted}")
    }

    @Test
    fun searchFlights_twoLegSlices_recordsReturnDate() {
        val v = vm()
        v.searchFlights(
            FlightQuery(slices = "SFO:JFK:2027-06-24,JFK:SFO:2027-06-28", adults = 1)
        )
        idle()
        val recent = repo.inserted.singleOrNull()
        assertEquals("2027-06-28", recent?.returnDate, "inserted=${repo.inserted}")
    }

    @Test
    fun searchFlights_oneWay_recordsNoReturnDate() {
        val v = vm()
        v.searchFlights(FlightQuery(slices = "SFO:JFK:2027-06-24", adults = 1))
        idle()
        val recent = repo.inserted.singleOrNull()
        assertEquals("2027-06-24", recent?.depart, "inserted=${repo.inserted}")
        assertNull(recent?.returnDate, "inserted=${repo.inserted}")
    }
}
