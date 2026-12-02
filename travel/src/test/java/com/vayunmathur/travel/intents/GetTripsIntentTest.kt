package com.vayunmathur.travel.intents

import com.vayunmathur.library.intents.travel.TripSummaryData
import com.vayunmathur.library.intents.travel.TripsQuery
import com.vayunmathur.travel.data.BookedTrip
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

/**
 * `travel_get_trips` provider contract: cap, window filtering and the
 * summaries-only guarantee. Seeded trips carry sensitive stored values;
 * none of them may appear in a summary or its serialized form.
 */
class GetTripsIntentTest {

    private val today: LocalDate = LocalDate.of(2026, 6, 15)

    private fun trip(
        id: String,
        route: String = "LHR → JFK",
        departDate: String = "2026-06-20",
        type: String = "flight",
    ) = BookedTrip(
        orderId = id,
        bookingReference = "SECRETREF-$id",
        route = route,
        departDate = departDate,
        amount = "987654.00",
        currency = "USD",
        passengersJson = """[{"givenName":"Ada","familyName":"Secret"}]""",
        status = "confirmed",
        type = type,
        lastName = "Secret",
        customerId = "cust-$id",
        createdAt = 1_000L,
    )

    @Test
    fun limitIsCappedAtTenAndDefaultsToFive() {
        val trips = (1..25).map { trip("t$it", departDate = "2026-06-${15 + (it % 10)}") }
        assertEquals(10, selectTripSummaries(trips, TripsQuery("all", 50), today).size)
        assertEquals(10, selectTripSummaries(trips, TripsQuery("all", 10), today).size)
        assertEquals(5, selectTripSummaries(trips, TripsQuery("all", 0), today).size)
        assertEquals(5, validatedTripsQuery(TripsQuery("bogus", -1)).limit)
        assertEquals("upcoming", validatedTripsQuery(TripsQuery("bogus", -1)).`when`)
    }

    @Test
    fun windowsFilterAndSortProviderSide() {
        val trips = listOf(
            trip("past", departDate = "2026-06-01"),
            trip("soon", departDate = "2026-06-16"),
            trip("later", departDate = "2026-07-01"),
        )
        assertEquals(
            listOf("soon", "later"),
            selectTripSummaries(trips, TripsQuery("upcoming", 10), today).map { it.id },
        )
        assertEquals(
            listOf("past"),
            selectTripSummaries(trips, TripsQuery("past", 10), today).map { it.id },
        )
        assertEquals(3, selectTripSummaries(trips, TripsQuery("all", 10), today).size)
    }

    @Test
    fun summaryHasNameDatesStatusAndDestinationCount() {
        val summary = trip("t1", route = "LHR → JFK → LHR", departDate = "2026-06-20")
            .toTripSummary()
        assertEquals("LHR → JFK → LHR", summary.name)
        assertEquals(LocalDate.of(2026, 6, 20).toEpochDay() * 86_400_000L, summary.startMillis)
        assertEquals("confirmed", summary.status)
        assertEquals(1, summary.destinationCount)
        assertEquals(1, trip("t2", route = "Paris Hotel", type = "stay").toTripSummary().destinationCount)
        assertEquals(0, destinationCount(""))
        assertTrue(trip("t3", route = "x".repeat(200)).toTripSummary().name.length <= 120)
    }

    @Test
    fun dtoHasNoSensitiveFieldsAndSummariesLeakNothing() {
        val fieldNames = TripSummaryData::class.java.declaredFields
            .filter { !it.isSynthetic && it.name != "Companion" && it.name != "\$stable" }
            .map { it.name.lowercase() }
        val banned = listOf(
            "passenger", "booking", "reference", "payment", "amount",
            "currency", "customer", "lastname", "givenname", "familyname",
            "email", "phone", "card", "price", "total",
        )
        banned.forEach { word ->
            assertFalse(fieldNames.any { it.contains(word) }, "field leaks $word: $fieldNames")
        }
        assertEquals(
            setOf("id", "name", "startmillis", "endmillis", "status", "type", "destinationcount"),
            fieldNames.toSet(),
        )
        val summaries = selectTripSummaries(listOf(trip("t1")), TripsQuery("all", 10), today)
        val json = Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(TripSummaryData.serializer()),
            summaries,
        )
        listOf("SECRETREF", "Ada", "Secret", "987654", "cust-").forEach { secret ->
            assertFalse(json.contains(secret), "summary leaked $secret: $json")
        }
    }
}
