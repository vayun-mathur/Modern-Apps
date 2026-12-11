package com.vayunmathur.travel.intents

import com.vayunmathur.library.intents.travel.TripSummaryData
import com.vayunmathur.library.intents.travel.TripsQuery
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_TYPE_STAY
import java.time.LocalDate

/** Hard provider-side cap for `travel_get_trips` (audit: limit at most 10). */
const val MAX_TRIP_LIMIT = 10

/** Default result count when the caller asks for none or an invalid count. */
const val DEFAULT_TRIP_LIMIT = 5

/** Display-name cap so one summary stays a short model-facing line. */
const val MAX_TRIP_NAME_CHARS = 120

private const val MILLIS_PER_DAY = 86_400_000L
private const val ISO_DATE_LENGTH = 10
private const val ROUND_TRIP_SUFFIX = "(round trip)"

/** Validated query: unknown windows fall back to upcoming, limit clamped. */
fun validatedTripsQuery(query: TripsQuery): TripsQuery {
    val window = query.`when`.trim().lowercase()
        .takeIf { it == "upcoming" || it == "past" || it == "all" } ?: "upcoming"
    val limit = if (query.limit <= 0) DEFAULT_TRIP_LIMIT else query.limit.coerceAtMost(MAX_TRIP_LIMIT)
    return TripsQuery(`when` = window, limit = limit)
}

/** Distinct destinations named by a stored route, without exposing it raw. */
fun destinationCount(route: String): Int {
    val cleaned = route.trim()
    if (cleaned.isBlank()) return 0
    if (!cleaned.contains('→')) return 1
    val parts = cleaned.split('→')
        .map { it.replace(ROUND_TRIP_SUFFIX, "").trim() }
        .filter { it.isNotBlank() }
    val origin = parts.firstOrNull()
    return parts.drop(1).filter { it != origin }.distinct().size
}

private fun tripDate(trip: BookedTrip): LocalDate? =
    runCatching { LocalDate.parse(trip.departDate.take(ISO_DATE_LENGTH)) }.getOrNull()

/** Maps one stored trip to its summary; only summary fields are copied. */
fun BookedTrip.toTripSummary(): TripSummaryData {
    val date = tripDate(this)
    return TripSummaryData(
        id = orderId,
        name = route.trim().ifBlank {
            if (type == TRIP_TYPE_STAY) "Stay" else "Flight trip"
        }.take(MAX_TRIP_NAME_CHARS),
        startMillis = date?.toEpochDay()?.times(MILLIS_PER_DAY),
        status = status,
        type = type,
        destinationCount = destinationCount(route),
    )
}

/**
 * Provider-side selection: filter by window, sort, then cap. Trips with
 * no parseable date count as upcoming and sort last there.
 */
fun selectTripSummaries(
    trips: List<BookedTrip>,
    query: TripsQuery,
    today: LocalDate,
): List<TripSummaryData> {
    val validated = validatedTripsQuery(query)
    val filtered = trips.filter { trip ->
        val date = tripDate(trip)
        when (validated.`when`) {
            "past" -> date != null && date.isBefore(today)
            "all" -> true
            else -> date == null || !date.isBefore(today)
        }
    }
    val sorted = if (validated.`when` == "upcoming") {
        filtered.sortedWith(
            compareBy<BookedTrip> { tripDate(it) == null }
                .thenBy { tripDate(it) }
                .thenByDescending { it.createdAt },
        )
    } else {
        filtered.sortedWith(
            compareBy<BookedTrip> { tripDate(it) == null }
                .thenByDescending { tripDate(it) }
                .thenByDescending { it.createdAt },
        )
    }
    return sorted.take(validated.limit).map { it.toTripSummary() }
}
