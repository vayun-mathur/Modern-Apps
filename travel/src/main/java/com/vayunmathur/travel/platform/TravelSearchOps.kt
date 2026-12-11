package com.vayunmathur.travel.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.travel.data.AirportCatalog
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.data.Vertical
import com.vayunmathur.travel.domain.faresForItineraryPair
import com.vayunmathur.travel.domain.groupOutboundSlices
import com.vayunmathur.travel.domain.roundTripOffers
import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.network.PlaceDto
import com.vayunmathur.travel.network.TravelApi
import kotlinx.coroutines.launch

/** Airport/city suggestions for [query] from the offline catalog; never throws. */
suspend fun TravelViewModel.autocomplete(query: String): List<PlaceDto> {
    AirportCatalog.ensureLoaded(getApplication())
    return runCatching { AirportCatalog.search(query) }
        .onFailure { t ->
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.error("Travel.SearchOps", "Airport autocomplete failed", t)
        }
        .getOrDefault(emptyList())
}

/** Parsed first-leg details used for the recent-search label, plus the return date of a second leg. */
private data class FirstLeg(
    val origin: String,
    val destination: String,
    val depart: String,
    val returnDate: String? = null,
)

private fun parseFirstLeg(slices: String): FirstLeg {
    val legs = slices.split(',')
    val parts = legs.firstOrNull().orEmpty().split(':')
    // The second leg of a round trip carries the return date; dropping it
    // would re-run the recent as a one-way search (see openRecent, which
    // rebuilds the two-leg slices from returnDate).
    val returnDate = legs.getOrNull(1)?.split(':')?.getOrNull(2)?.ifBlank { null }
    return FirstLeg(
        origin = parts.getOrNull(0).orEmpty(),
        destination = parts.getOrNull(1).orEmpty(),
        depart = parts.getOrNull(2).orEmpty(),
        returnDate = returnDate,
    )
}

private fun TravelViewModel.recordFlightSearch(query: FlightQuery, leg: FirstLeg) {
    recordRecent(
        RecentSearch(
            vertical = Vertical.FLIGHTS.name,
            label = "${leg.origin} → ${leg.destination} · ${TravelViewModel.prettyDate(leg.depart)}",
            origin = leg.origin,
            destination = leg.destination,
            depart = leg.depart,
            returnDate = leg.returnDate,
            adults = query.adults,
            cabin = query.cabin,
            children = query.children,
            infants = query.infants,
            maxConnections = query.maxConnections,
        )
    )
}

private suspend fun TravelViewModel.loyaltyParam(): String =
    repository.getAllFrequentFlyers()
        .joinToString(",") { "${it.airlineIata}:${it.accountNumber}" }

/**
 * Synchronous flight search: one `GET /flights` returns every offer;
 * sorting/filtering is on-device ([sortOffers][com.vayunmathur.travel.domain.sortOffers]).
 */
fun TravelViewModel.searchFlights(query: FlightQuery) {
    flightSearchJob?.cancel()
    currentQuery = query
    recordFlightSearch(query, parseFirstLeg(query.slices))
    flightsMutable.value = FlightResultsState(loading = true, hasSearched = true)
    flightSearchJob = viewModelScope.launch {
        val loyalty = loyaltyParam()
        runCatching {
            TravelApi.flights(
                slices = query.slices,
                adults = query.adults,
                children = query.children,
                infants = query.infants,
                cabin = query.cabin,
                maxConnections = query.maxConnections,
                loyalty = loyalty,
            )
        }
            .onSuccess { result ->
                flightsMutable.value = FlightResultsState(
                    hasSearched = true,
                    offerRequestId = result.offerRequestId,
                    allOffers = result.offers,
                )
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                flightsMutable.value = FlightResultsState(error = errorMessage(it), hasSearched = true)
            }
    }
}

/** Change the on-device sort (no re-fetch). */
fun TravelViewModel.setSort(sort: OfferSort) {
    flightsMutable.value = flightsMutable.value.copy(sort = sort)
}

fun TravelViewModel.setMaxStopsFilter(maxStops: Int?) {
    flightsMutable.value = flightsMutable.value.copy(
        filters = flightsMutable.value.filters.copy(maxStops = maxStops),
    )
}

fun TravelViewModel.toggleAirlineFilter(iata: String) {
    val current = flightsMutable.value.filters.airlines
    val next = if (iata in current) current - iata else current + iata
    flightsMutable.value = flightsMutable.value.copy(filters = flightsMutable.value.filters.copy(airlines = next))
}

fun TravelViewModel.setFareBrandFilter(fareBrand: String?) {
    flightsMutable.value = flightsMutable.value.copy(
        filters = flightsMutable.value.filters.copy(fareBrand = fareBrand),
    )
}

fun TravelViewModel.clearFilters() {
    flightsMutable.value = flightsMutable.value.copy(filters = FlightFilters())
}

/** Seed the review screen with the tapped offer; clear any prior ancillaries. */
fun TravelViewModel.selectOffer(offer: OfferDto) {
    offerRefreshJob?.cancel()
    ancillariesJob?.cancel()
    checkoutJob?.cancel()
    reviewMutable.value = OfferReviewState(offer = offer)
    selectedOfferIdsMutable.value = listOf(offer.offerId)
    selectedBaggageMutable.value = emptyMap()
    selectedExtrasMutable.value = emptyMap()
    selectedSeatsMutable.value = emptyMap()
    seatMapMutable.value = SeatMapState()
    ancillariesMutable.value = AncillariesState()
    currentTrip = null
    savedServices = emptyList()
    bookingMutable.value = BookingState.Idle
    checkoutMutable.value = CheckoutState.Idle
    tripPollMutable.value = TripPollState.Idle
}

/**
 * Seed the review screen with several offers (round-trip: outbound + inbound
 * fares); booking posts all ids in one trip.
 */
fun TravelViewModel.selectOffers(offers: List<OfferDto>) {
    offerRefreshJob?.cancel()
    ancillariesJob?.cancel()
    checkoutJob?.cancel()
    val first = offers.firstOrNull()
    reviewMutable.value = OfferReviewState(offer = first)
    selectedOfferIdsMutable.value = offers.map { it.offerId }
    selectedBaggageMutable.value = emptyMap()
    selectedExtrasMutable.value = emptyMap()
    selectedSeatsMutable.value = emptyMap()
    seatMapMutable.value = SeatMapState()
    ancillariesMutable.value = AncillariesState()
    currentTrip = null
    savedServices = emptyList()
    bookingMutable.value = BookingState.Idle
    checkoutMutable.value = CheckoutState.Idle
    tripPollMutable.value = TripPollState.Idle
}

/**
 * Re-read the chosen offer right before booking (offers expire) — and the
 * only server call the review screen needs (process-death restore).
 */
fun TravelViewModel.refreshOffer(offerId: String) {
    offerRefreshJob?.cancel()
    reviewMutable.value = reviewMutable.value.copy(loading = true, error = null)
    offerRefreshJob = viewModelScope.launch {
        runCatching { TravelApi.offer(offerId) }
            .onSuccess { reviewMutable.value = OfferReviewState(offer = it) }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                // Keep the offer on screen; the review page blocks Continue until it verifies.
                reviewMutable.value = reviewMutable.value.copy(loading = false, error = errorMessage(it))
            }
    }
}

/**
 * Start the round-trip partial flow: one synchronous search, then group
 * on-device (outbound slices first).
 */
fun TravelViewModel.startPartialSearch(query: FlightQuery) {
    partialSearchJob?.cancel()
    // Round trips enter through here, not searchFlights: record the recent
    // here too, or a round-trip search leaves no (or a one-way) recent.
    recordFlightSearch(query, parseFirstLeg(query.slices))
    partialFlowMutable.value = PartialFlowState(loading = true)
    partialSearchJob = viewModelScope.launch {
        val loyalty = loyaltyParam()
        runCatching {
            TravelApi.flights(
                slices = query.slices,
                adults = query.adults,
                children = query.children,
                infants = query.infants,
                cabin = query.cabin,
                maxConnections = query.maxConnections,
                loyalty = loyalty,
            )
        }
            .onSuccess { result ->
                val offers = roundTripOffers(result.offers)
                partialFlowMutable.value = PartialFlowState(
                    allOffers = offers,
                    step = 0,
                    offers = groupOutboundSlices(offers),
                )
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                partialFlowMutable.value = PartialFlowState(error = errorMessage(it))
            }
    }
}

/** Round-trip step 2: fares for the chosen outbound+inbound pair. */
fun TravelViewModel.loadPartialFares(outboundSignature: String, inboundSignature: String) {
    val all = partialFlowMutable.value.allOffers
    if (all.isEmpty()) {
        partialFlowMutable.value = partialFlowMutable.value.copy(error = "Restart your search.")
        return
    }
    partialFlowMutable.value = partialFlowMutable.value.copy(
        loading = false,
        error = null,
        step = 2,
        outboundSignature = outboundSignature,
        inboundSignature = inboundSignature,
        offers = faresForItineraryPair(all, outboundSignature, inboundSignature),
    )
}

/** Look up a partial-flow offer by id (for seeding the review screen). */
fun TravelViewModel.partialOfferById(offerId: String): OfferDto? =
    partialFlowMutable.value.allOffers.find { it.offerId == offerId }
        ?: partialFlowMutable.value.offers.find { it.offerId == offerId }

/** Load the airline reference list once (for the frequent-flyer picker). */
fun TravelViewModel.loadAirlines() {
    if (airlinesMutable.value.isNotEmpty()) return
    viewModelScope.launch {
        AirportCatalog.ensureLoaded(getApplication())
        airlinesMutable.value = AirportCatalog.airlines()
    }
}

/** Load the aircraft reference list once, to label segments by aircraft name. */
fun TravelViewModel.loadAircraft() {
    if (aircraftMutable.value.isNotEmpty()) return
    viewModelScope.launch {
        AirportCatalog.ensureLoaded(getApplication())
        aircraftMutable.value = AirportCatalog.aircraft()
    }
}

/** Load the cities reference list once, to improve place labels. */
fun TravelViewModel.loadCities() {
    if (citiesMutable.value.isNotEmpty()) return
    viewModelScope.launch {
        AirportCatalog.ensureLoaded(getApplication())
        citiesMutable.value = AirportCatalog.cities()
    }
}

/** Human aircraft name for an IATA aircraft code, falling back to the code. */
fun TravelViewModel.aircraftName(iataCode: String): String = AirportCatalog.aircraftName(iataCode)

/** City name for an IATA city code, falling back to the code. */
fun TravelViewModel.cityName(iataCode: String): String = AirportCatalog.cityName(iataCode)

/** Airline name for an IATA code (operating-carrier disclosure), falling back to the code. */
fun TravelViewModel.airlineName(iataCode: String): String =
    AirportCatalog.airlineName(iataCode).ifBlank { iataCode }
