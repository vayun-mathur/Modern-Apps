package com.vayunmathur.travel.intents

import com.vayunmathur.library.intents.travel.TripSummaryData
import com.vayunmathur.library.intents.travel.TripsQuery
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.travel.data.TravelRepository
import java.time.LocalDate
import kotlinx.serialization.builtins.ListSerializer

/** Assistant tool `travel_get_trips`: stored trips as summaries only. */
class GetTripsIntent : AssistantIntent<TripsQuery, List<TripSummaryData>>(
    TripsQuery.serializer(),
    ListSerializer(TripSummaryData.serializer()),
) {
    override suspend fun performCalculation(input: TripsQuery): List<TripSummaryData> =
        selectTripSummaries(
            TravelRepository.get(this).getAllBookedTrips(),
            input,
            LocalDate.now(),
        )
}
