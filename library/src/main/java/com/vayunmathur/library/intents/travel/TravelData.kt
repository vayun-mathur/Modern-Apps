package com.vayunmathur.library.intents.travel

import kotlinx.serialization.Serializable

/**
 * Shared wire DTOs for Travel's cross-app assistant intent
 * (`com.vayunmathur.travel.intents.GetTripsIntent`), answered only for a
 * co-signed caller behind `com.vayunmathur.travel.permissions.ACCESS_TRAVEL`.
 *
 * Summaries only by design: a row carries a display name, dates, status,
 * kind and a destination count. It never carries traveller, reference or
 * cost fields, and there is no write intent in this package.
 *
 * Every field has a default so older/newer callers can omit fields without
 * breaking decode (library DTO-compat rule).
 */

/** Which trips to list: `upcoming` (default), `past` or `all`. */
@Serializable
data class TripsQuery(
    val `when`: String = "upcoming",
    val limit: Int = 5,
)

/**
 * One booked trip as a summary. [id] is the on-device trip key.
 * [startMillis] / [endMillis] are epoch milliseconds at UTC midnight of
 * the trip date; [endMillis] is null when no return or checkout date is
 * stored on device. [destinationCount] counts distinct destinations, so
 * the model never needs the underlying itinerary rows.
 */
@Serializable
data class TripSummaryData(
    val id: String = "",
    val name: String = "",
    val startMillis: Long? = null,
    val endMillis: Long? = null,
    val status: String = "",
    val type: String = "",
    val destinationCount: Int = 0,
)
