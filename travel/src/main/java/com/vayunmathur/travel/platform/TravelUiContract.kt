package com.vayunmathur.travel.platform

import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.network.OrderDetailDto
import com.vayunmathur.travel.network.SeatElementDto
import com.vayunmathur.travel.network.StaySearchResultDto

/**
 * The UI contract for the screens the store listing images are rendered from.
 *
 * Those screens take state values plus an actions interface rather than [TravelViewModel]
 * and the nav back stack, so they can be rendered by a `@Preview` — see
 * `src/screenshotTest`. The `*Page` composables stay as thin binders over the ViewModel;
 * everything below lives in `util` alongside the existing `*State` classes, so `ui` depends
 * on `util` and never the reverse.
 *
 * Navigation is part of the actions rather than a separate set of lambdas: every one of
 * these screens has a back arrow plus at least one forward destination, and the binder is
 * the single place that knows about both the ViewModel and the back stack.
 */

/**
 * Everything the order-detail screen draws: the booked trip, plus refresh and
 * complete-payment actions while the payment is still pending.
 */
data class OrderDetailUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val order: OrderDetailDto? = null,
    val refreshing: Boolean = false,
    val checkout: CheckoutState = CheckoutState.Idle,
    /** True when the stored trip is booked with a reference and can export a Wallet pass. */
    val walletEligible: Boolean = false,
)

/**
 * Flight-results callbacks. Every method has a no-op default so a preview can render the
 * screen without supplying behaviour — [Noop] is the whole implementation a preview needs.
 */
interface FlightResultsActions {
    fun setSort(sort: OfferSort) {}
    fun setMaxStopsFilter(maxStops: Int?) {}
    fun toggleAirlineFilter(iata: String) {}
    fun setFareBrandFilter(fareBrand: String?) {}

    /** Re-run the current search, which is how lapsed offers are refreshed. */
    fun refreshOffers() {}

    fun openOffer(offer: OfferDto) {}
    fun back() {}

    /** Shared constants and helpers for FlightResultsActions. */
    companion object {
        val Noop: FlightResultsActions = object : FlightResultsActions {}
    }
}

/** Seat-map callbacks. Same no-op-default arrangement as [FlightResultsActions]. */
interface SeatMapActions {
    /** Tap [seat] on [segmentId] for the passenger currently being seated. */
    fun toggleSeat(segmentId: String, passengerId: String, seat: SeatElementDto) {}

    /** Finish picking seats and return to the ancillaries step. */
    fun done() {}

    fun back() {}

    /** Shared constants and helpers for SeatMapActions. */
    companion object {
        val Noop: SeatMapActions = object : SeatMapActions {}
    }
}

/** Stay-results callbacks. Same no-op-default arrangement as [FlightResultsActions]. */
interface StayResultsActions {
    fun openStay(result: StaySearchResultDto) {}
    fun back() {}

    /** Shared constants and helpers for StayResultsActions. */
    companion object {
        val Noop: StayResultsActions = object : StayResultsActions {}
    }
}

/** Order-detail callbacks. Same no-op-default arrangement as [FlightResultsActions]. */
interface OrderDetailActions {
    fun refresh() {}
    fun addToWallet() {}
    fun completePayment() {}
    fun acceptNewPrice() {}
    fun openChange(orderId: String) {}
    fun openCancel(orderId: String) {}
    fun back() {}

    /** Shared constants and helpers for OrderDetailActions. */
    companion object {
        val Noop: OrderDetailActions = object : OrderDetailActions {}
    }
}

/** Home (flights/stays search) callbacks. Same no-op-default arrangement. */
interface HomeActions {
    fun onFlightState(state: com.vayunmathur.travel.ui.FlightFormState) {}
    fun onStayState(state: com.vayunmathur.travel.ui.StayFormState) {}
    fun searchFlights(query: FlightQuery) {}
    fun searchStays(
        place: String,
        checkIn: String,
        checkOut: String,
        rooms: Int,
        adults: Int,
        latitude: Double?,
        longitude: Double?,
    ) {}
    fun openTrips() {}
    fun openSettings() {}
    fun clearRecents() {}
    fun openRecent(recent: com.vayunmathur.travel.data.RecentSearch) {}
    fun openTrip(trip: com.vayunmathur.travel.data.BookedTrip) {}
    fun seeAllTrips() {}
    fun selectFlights() {}
    fun selectStays() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: HomeActions = object : HomeActions {}
    }
}

/** Offer-review callbacks. */
interface OfferReviewActions {
    fun continueToPassengers(offer: OfferDto) {}
    fun refreshOffer(offerId: String) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: OfferReviewActions = object : OfferReviewActions {}
    }
}

/** Round-trip outbound-selection callbacks. */
interface OutboundSelectActions {
    fun pickReturn(offer: OfferDto, outboundSignature: String) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: OutboundSelectActions = object : OutboundSelectActions {}
    }
}

/** Round-trip fare-selection callbacks. */
interface FareSelectActions {
    fun selectFare(offer: OfferDto) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: FareSelectActions = object : FareSelectActions {}
    }
}

/** Ancillaries (extras) callbacks. */
interface AncillariesActions {
    fun setBaggageQuantity(serviceId: String, quantity: Long) {}
    fun setExtraQuantity(serviceId: String, quantity: Long) {}
    fun retrySeatMaps() {}
    fun openSeatMap(offerId: String, segmentId: String) {}
    fun continueToPayment(offer: OfferDto) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: AncillariesActions = object : AncillariesActions {}
    }
}

/** Passengers-form callbacks. */
interface PassengersActions {
    fun prefillProfile(customer: com.vayunmathur.travel.data.Customer) {}
    fun updatePassenger(index: Int, passenger: com.vayunmathur.travel.network.PassengerInputDto) {}
    fun createTrip() {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: PassengersActions = object : PassengersActions {}
    }
}

/** Payment callbacks. */
interface PaymentActions {
    fun pay() {}
    fun acceptNewPrice() {}
    fun retryCheckout() {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: PaymentActions = object : PaymentActions {}
    }
}

/** Flight-confirmation callbacks. */
interface ConfirmationActions {
    fun completePayment() {}
    fun addToWallet() {}
    fun refreshStatus() {}
    fun done() {}
    fun viewItinerary() {}
    fun viewTrips() {}
    fun backToSearch() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: ConfirmationActions = object : ConfirmationActions {}
    }
}

/** Stay-confirmation callbacks. */
interface StayConfirmationActions {
    fun completePayment() {}
    fun refreshStatus() {}
    fun done() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: StayConfirmationActions = object : StayConfirmationActions {}
    }
}

/** Cancellation callbacks. */
interface CancellationActions {
    fun confirm() {}
    fun done() {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: CancellationActions = object : CancellationActions {}
    }
}

/** Change-flight callbacks. */
interface ChangeActions {
    fun requestChange(slice: com.vayunmathur.travel.network.SliceDto, newDate: String) {}
    fun priceChange(offer: com.vayunmathur.travel.network.ChangeOfferDto) {}
    fun confirmChange(offer: com.vayunmathur.travel.network.ChangeOfferDto) {}
    fun done() {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: ChangeActions = object : ChangeActions {}
    }
}

/** Trips-hub callbacks. */
interface TripsActions {
    fun openTrip(trip: com.vayunmathur.travel.data.BookedTrip) {}
    fun refreshTrip(trip: com.vayunmathur.travel.data.BookedTrip) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: TripsActions = object : TripsActions {}
    }
}

/** Settings callbacks. */
interface SettingsActions {
    fun removeFrequentFlyer(airlineIata: String) {}
    fun saveFrequentFlyer(iata: String, number: String, name: String) {}
    fun removeCustomer(id: String) {}
    fun createCustomer(email: String, given: String, family: String, phone: String) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: SettingsActions = object : SettingsActions {}
    }
}

/** Stay-detail callbacks. */
interface StayDetailActions {
    fun openRate(rateId: String) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: StayDetailActions = object : StayDetailActions {}
    }
}

/** Stay-guests callbacks. */
interface StayGuestsActions {
    fun bookStay(guest: com.vayunmathur.travel.network.StayGuestInputDto, email: String, phone: String) {}
    fun back() {}

    /** Default no-op implementation for previews and tests. */
    companion object {
        val Noop: StayGuestsActions = object : StayGuestsActions {}
    }
}
