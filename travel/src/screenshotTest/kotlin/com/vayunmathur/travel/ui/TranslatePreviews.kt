package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_STATUS_CANCELLED
import com.vayunmathur.travel.data.TRIP_STATUS_FAILED
import com.vayunmathur.travel.data.TRIP_STATUS_PARTIAL
import com.vayunmathur.travel.data.TRIP_STATUS_PENDING_PAYMENT
import com.vayunmathur.travel.data.TRIP_STATUS_PROCESSING
import com.vayunmathur.travel.network.AirlineDto
import com.vayunmathur.travel.network.BaggageDto
import com.vayunmathur.travel.network.CancellationDto
import com.vayunmathur.travel.network.ChangeOfferDto
import com.vayunmathur.travel.network.ChangePriceDto
import com.vayunmathur.travel.network.CheckoutDto
import com.vayunmathur.travel.network.ConditionsDto
import com.vayunmathur.travel.network.IdentityDocumentDto
import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.network.OfferPassengerDto
import com.vayunmathur.travel.network.OrderDetailDto
import com.vayunmathur.travel.network.PassengerInputDto
import com.vayunmathur.travel.network.PenaltyRuleDto
import com.vayunmathur.travel.network.SeatCabinDto
import com.vayunmathur.travel.network.SeatElementDto
import com.vayunmathur.travel.network.SeatRowDto
import com.vayunmathur.travel.network.SeatSectionDto
import com.vayunmathur.travel.network.SegmentDto
import com.vayunmathur.travel.network.ServiceDto
import com.vayunmathur.travel.network.SliceDto
import com.vayunmathur.travel.network.StayRateDto
import com.vayunmathur.travel.network.StayRatesDto
import com.vayunmathur.travel.network.StayRoomDto
import com.vayunmathur.travel.network.TripAncillariesDto
import com.vayunmathur.travel.platform.AncillariesActions
import com.vayunmathur.travel.platform.AncillariesState
import com.vayunmathur.travel.platform.BookingState
import com.vayunmathur.travel.platform.CancellationActions
import com.vayunmathur.travel.platform.CancellationState
import com.vayunmathur.travel.platform.ChangeActions
import com.vayunmathur.travel.platform.ChangeState
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.platform.ConfirmationActions
import com.vayunmathur.travel.platform.FlightResultsActions
import com.vayunmathur.travel.platform.FlightResultsState
import com.vayunmathur.travel.platform.HomeActions
import com.vayunmathur.travel.platform.OfferReviewActions
import com.vayunmathur.travel.platform.OfferReviewState
import com.vayunmathur.travel.platform.OrderDetailActions
import com.vayunmathur.travel.platform.OrderDetailState
import com.vayunmathur.travel.platform.OrderDetailUiState
import com.vayunmathur.travel.platform.OutboundSelectActions
import com.vayunmathur.travel.platform.PartialFlowState
import com.vayunmathur.travel.platform.PassengersActions
import com.vayunmathur.travel.platform.PaymentActions
import com.vayunmathur.travel.platform.SeatMapActions
import com.vayunmathur.travel.platform.SeatMapState
import com.vayunmathur.travel.platform.SettingsActions
import com.vayunmathur.travel.platform.StayBookingState
import com.vayunmathur.travel.platform.StayDetailActions
import com.vayunmathur.travel.platform.StayGuestsActions
import com.vayunmathur.travel.platform.StayRatesState
import com.vayunmathur.travel.platform.StayResultsActions
import com.vayunmathur.travel.platform.StaySearchState
import com.vayunmathur.travel.platform.TripPollState
import com.vayunmathur.travel.platform.TripsActions

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val SEGMENT = "seg_0001"
private const val PAST_INSTANT = "2020-01-01T12:00:00Z"
private const val FUTURE_INSTANT = "2027-06-24T12:00:00Z"
private const val FIXED_CREATED_AT = 1785566534600L

/**
 * Non-store-listing previews (`group = "translate"`) covering secondary states —
 * empty states, loading/polling states, price changes, banners, snackbars, and
 * scrolled form sections — so every translatable string has an exact red-box
 * entry in `metadata_data/photos/travel/strings.json`.
 */
class TranslatePreviews {

    private fun sampleTrip(
        orderId: String = "ord_0001",
        ref: String = "K7QZ4M",
        route: String = "SFO → JFK",
        status: String = "confirmed",
        checkoutExpiresAt: String = "",
        failureMessage: String = "",
    ) = BookedTrip(
        orderId = orderId,
        bookingReference = ref,
        route = route,
        departDate = "2027-06-24",
        amount = "824.60",
        currency = "USD",
        status = status,
        tripId = orderId,
        checkoutExpiresAt = checkoutExpiresAt,
        failureMessage = failureMessage,
        createdAt = FIXED_CREATED_AT,
    )

    private fun sampleOffer(
        expiresAt: String = "",
        refundPolicy: String = "",
        changePolicy: String = "",
        segments: List<SegmentDto> = listOf(
            SegmentDto(
                id = SEGMENT,
                carrier = "Alaska Airlines",
                carrierIata = "AS",
                flightNumber = "AS 6",
                origin = "SFO",
                destination = "JFK",
                departureAt = "2027-06-24T07:15:00",
                arrivalAt = "2027-06-24T15:50:00",
                baggages = listOf(BaggageDto(type = "carry_on", quantity = 1)),
            ),
        ),
        passengers: List<OfferPassengerDto> = listOf(OfferPassengerDto(id = "pax_1", type = "adult")),
    ) = OfferDto(
        offerId = "off_0001",
        totalAmount = "412.30",
        currency = "USD",
        owner = "Alaska Airlines",
        ownerIata = "AS",
        fareBrand = "Main",
        expiresAt = expiresAt,
        refundPolicy = refundPolicy,
        changePolicy = changePolicy,
        passengers = passengers,
        conditions = ConditionsDto(
            refundBeforeDeparture = PenaltyRuleDto(allowed = true),
            changeBeforeDeparture = PenaltyRuleDto(allowed = true),
        ),
        slices = listOf(
            SliceDto(
                id = "sli_0001",
                origin = "SFO",
                destination = "JFK",
                departureAt = "2027-06-24T07:15:00",
                arrivalAt = "2027-06-24T15:50:00",
                durationMinutes = 335,
                stops = 0,
                segments = segments,
            ),
        ),
    )

    private fun sampleOrder(ticketNumbers: List<String> = emptyList()) = OrderDetailDto(
        orderId = "ord_0001",
        bookingReference = "K7QZ4M",
        totalAmount = "824.60",
        currency = "USD",
        status = "confirmed",
        paymentStatus = "paid",
        passengerNames = listOf("Jane Ashworth"),
        ticketNumbers = ticketNumbers,
        slices = listOf(
            SliceDto(
                id = "sli_out",
                origin = "SFO",
                destination = "JFK",
                departureAt = "2027-06-24T07:15:00",
                arrivalAt = "2027-06-24T15:50:00",
                durationMinutes = 335,
                segments = listOf(
                    SegmentDto(
                        id = "seg_out",
                        carrier = "Alaska Airlines",
                        carrierIata = "AS",
                        flightNumber = "AS 6",
                        origin = "SFO",
                        destination = "JFK",
                        departureAt = "2027-06-24T07:15:00",
                        arrivalAt = "2027-06-24T15:50:00",
                    ),
                ),
            ),
        ),
    )

    private fun seat(designator: String, price: String? = "24.00", available: Boolean = true) = SeatElementDto(
        type = "seat",
        designator = designator,
        available = available,
        serviceId = "ase_$designator",
        totalAmount = price,
        totalCurrency = "USD",
    )

    private fun adultPassenger() = PassengerInputDto(
        id = "pax_1",
        title = "ms",
        givenName = "Jane",
        familyName = "Ashworth",
        bornOn = "1990-05-17",
        gender = "f",
        email = "jane@example.com",
        phoneNumber = "+14155550123",
        identityDocument = IdentityDocumentDto(
            uniqueIdentifier = "AB1234567",
            issuingCountryCode = "GB",
            expiresOn = "2032-05-17",
        ),
    )

    @PreviewTest
    @Preview(name = "90-flights-home-options", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90FlightsHomeOptions() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                HomeScreen(
                    isStays = false,
                    flightForm = FlightFormState(
                        tripType = TripType.ONE_WAY,
                        cabin = Cabin.PREMIUM,
                        maxStops = MaxStops.NONSTOP,
                        origin = "SFO",
                        originText = "SFO · San Francisco",
                        destination = "JFK",
                        destinationText = "JFK · New York",
                        depart = "2027-06-24",
                    ),
                    stayForm = StayFormState(),
                    recents = emptyList(),
                    trips = listOf(
                        sampleTrip("ord_1", "K7QZ4M", "SFO → JFK"),
                        sampleTrip("ord_2", "B2NM8P", "LAX → LHR"),
                        sampleTrip("ord_3", "C4RT9Q", "SEA → NRT"),
                        sampleTrip("ord_4", "D6VW1X", "ORD → CDG"),
                    ),
                    backStack = rememberNavBackStack(Route.FlightsHome),
                    autocomplete = { emptyList() },
                    staySuggestions = { emptyList() },
                    actions = HomeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-flights-home-business", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91FlightsHomeBusiness() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                HomeScreen(
                    isStays = false,
                    flightForm = FlightFormState(
                        cabin = Cabin.BUSINESS,
                        maxStops = MaxStops.ONE,
                        origin = "SFO",
                        originText = "SFO · San Francisco",
                        destination = "JFK",
                        destinationText = "JFK · New York",
                        depart = "2027-06-24",
                        returnDate = "2027-07-02",
                    ),
                    stayForm = StayFormState(),
                    recents = emptyList(),
                    trips = emptyList(),
                    backStack = rememberNavBackStack(Route.FlightsHome),
                    autocomplete = { emptyList() },
                    staySuggestions = { emptyList() },
                    actions = HomeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-flights-home-first", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92FlightsHomeFirst() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                HomeScreen(
                    isStays = false,
                    flightForm = FlightFormState(
                        cabin = Cabin.FIRST,
                        origin = "SFO",
                        originText = "SFO · San Francisco",
                        destination = "JFK",
                        destinationText = "JFK · New York",
                        depart = "2027-06-24",
                        returnDate = "2027-07-02",
                    ),
                    stayForm = StayFormState(),
                    recents = emptyList(),
                    trips = emptyList(),
                    backStack = rememberNavBackStack(Route.FlightsHome),
                    autocomplete = { emptyList() },
                    staySuggestions = { emptyList() },
                    actions = HomeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-flight-results-held", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93FlightResultsHeld() {
        DynamicTheme(darkTheme = true) {
            FlightResultsScreen(
                title = "SFO → JFK",
                state = FlightResultsState(
                    hasSearched = true,
                    offerRequestId = "orq_0001",
                    allOffers = listOf(sampleOffer(expiresAt = FUTURE_INSTANT)),
                ),
                actions = FlightResultsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-flight-results-refreshing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94FlightResultsRefreshing() {
        DynamicTheme(darkTheme = true) {
            FlightResultsScreen(
                title = "SFO → JFK",
                state = FlightResultsState(
                    hasSearched = true,
                    offerRequestId = "orq_0001",
                    allOffers = listOf(sampleOffer(expiresAt = PAST_INSTANT)),
                ),
                actions = FlightResultsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-flight-results-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95FlightResultsEmpty() {
        DynamicTheme(darkTheme = true) {
            FlightResultsScreen(
                title = "SFO → JFK",
                state = FlightResultsState(hasSearched = true, allOffers = emptyList()),
                actions = FlightResultsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-flight-results-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96FlightResultsLoading() {
        DynamicTheme(darkTheme = true) {
            FlightResultsScreen(
                title = "SFO → JFK",
                state = FlightResultsState(loading = true, hasSearched = true),
                actions = FlightResultsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-offer-review-policies", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97OfferReviewPolicies() {
        DynamicTheme(darkTheme = true) {
            OfferReviewScreen(
                offerId = "off_0001",
                state = OfferReviewState(
                    offer = sampleOffer(
                        expiresAt = FUTURE_INSTANT,
                        refundPolicy = "Refundable before departure",
                        changePolicy = "Changeable with fee",
                        segments = listOf(
                            SegmentDto(
                                id = "seg_1",
                                carrier = "Alaska Airlines",
                                carrierIata = "AS",
                                flightNumber = "2001",
                                operatingCarrierIata = "QX",
                                origin = "SFO",
                                destination = "SEA",
                                departureAt = "2027-06-24T07:15:00",
                                arrivalAt = "2027-06-24T09:20:00",
                                baggages = listOf(BaggageDto(type = "carry_on", quantity = 1)),
                            ),
                            SegmentDto(
                                id = "seg_2",
                                carrier = "SkyWest",
                                carrierIata = "",
                                flightNumber = "",
                                operatingCarrierIata = "OO",
                                origin = "SEA",
                                destination = "JFK",
                                departureAt = "2027-06-24T10:30:00",
                                arrivalAt = "2027-06-24T18:50:00",
                            ),
                        ),
                    ),
                ),
                airlineName = { code ->
                    when (code) {
                        "QX" -> "Horizon Air"
                        "OO" -> "SkyWest Airlines"
                        else -> code
                    }
                },
                actions = OfferReviewActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-offer-review-refreshing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98OfferReviewRefreshing() {
        DynamicTheme(darkTheme = true) {
            OfferReviewScreen(
                offerId = "off_0001",
                state = OfferReviewState(offer = sampleOffer(expiresAt = PAST_INSTANT)),
                airlineName = { it },
                actions = OfferReviewActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-outbound-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99OutboundEmpty() {
        DynamicTheme(darkTheme = true) {
            OutboundSelectScreen(
                state = PartialFlowState(allOffers = emptyList()),
                actions = OutboundSelectActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-ancillaries-pending", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100AncillariesPending() {
        DynamicTheme(darkTheme = true) {
            AncillariesScreen(
                state = AncillariesState(
                    seatMapsLoading = true,
                    ancillaries = TripAncillariesDto(
                        services = listOf(
                            ServiceDto(
                                id = "svc_bag",
                                type = "baggage",
                                title = "",
                                totalAmount = "35.00",
                                totalCurrency = "USD",
                                maxQuantity = 2,
                                passengerIds = listOf("pax_1"),
                            ),
                            ServiceDto(
                                id = "svc_extra",
                                type = "priority",
                                title = "",
                                totalAmount = "18.00",
                                totalCurrency = "USD",
                                maxQuantity = 1,
                                passengerIds = listOf("pax_2"),
                            ),
                        ),
                    ),
                ),
                offer = sampleOffer(
                    passengers = listOf(
                        OfferPassengerDto(id = "pax_1", type = "adult"),
                        OfferPassengerDto(id = "pax_2", type = "child", age = 8),
                    ),
                ),
                selectedBaggage = mapOf("svc_bag" to 1L),
                selectedExtras = emptyMap(),
                selectedSeats = mapOf("$SEGMENT|pax_1" to seat("14A")),
                actions = AncillariesActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-ancillaries-no-offer", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101AncillariesNoOffer() {
        DynamicTheme(darkTheme = true) {
            AncillariesScreen(
                state = AncillariesState(),
                offer = null,
                selectedBaggage = emptyMap(),
                selectedExtras = emptyMap(),
                selectedSeats = emptyMap(),
                actions = AncillariesActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-seat-map-multi", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102SeatMapMulti() {
        DynamicTheme(darkTheme = true) {
            SeatMapScreen(
                segmentId = SEGMENT,
                state = SeatMapState(
                    cabins = listOf(
                        SeatCabinDto(
                            segmentId = SEGMENT,
                            cabinClass = "economy",
                            aisles = 1,
                            rows = listOf(
                                SeatRowDto(
                                    sections = listOf("ABC", "DEF").map { letters ->
                                        SeatSectionDto(
                                            elements = letters.map { letter -> seat("14$letter", "38.00") },
                                        )
                                    },
                                ),
                            ),
                        ),
                    ),
                ),
                selectedSeats = mapOf(
                    "$SEGMENT|pax_1" to seat("14C", "38.00"),
                    "$SEGMENT|pax_2" to seat("14D", "38.00"),
                ),
                actions = SeatMapActions.Noop,
                passengers = listOf(
                    SeatPassenger("pax_1", "Jane"),
                    SeatPassenger("pax_2", "Tom"),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "103-seat-map-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103SeatMapEmpty() {
        DynamicTheme(darkTheme = true) {
            SeatMapScreen(
                segmentId = SEGMENT,
                state = SeatMapState(cabins = emptyList()),
                selectedSeats = emptyMap(),
                actions = SeatMapActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "104-passengers-child-contacts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104PassengersChildContacts() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                PassengersScreen(
                    passengers = listOf(
                        PassengerInputDto(
                            id = "pax_1",
                            title = "miss",
                            givenName = "Lily",
                            familyName = "Ashworth",
                            bornOn = "2019-04-12",
                            gender = "f",
                        ),
                    ),
                    offerPassengers = listOf(OfferPassengerDto(id = "pax_1", type = "child", age = 8)),
                    identityRequired = false,
                    missingMessage = null,
                    missingFields = emptyList(),
                    profiles = emptyList(),
                    airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                    booking = BookingState.Idle,
                    backStack = rememberNavBackStack(Route.Passengers("off_0001")),
                    actions = PassengersActions.Noop,
                    canImportContacts = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "105-passengers-passport-infant", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105PassengersPassportInfant() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                PassengersScreen(
                    passengers = listOf(
                        adultPassenger(),
                        PassengerInputDto(
                            id = "pax_2",
                            title = "miss",
                            givenName = "Mia",
                            familyName = "Ashworth",
                            bornOn = "2026-01-10",
                            gender = "f",
                        ),
                    ),
                    offerPassengers = listOf(
                        OfferPassengerDto(id = "pax_1", type = "adult"),
                        OfferPassengerDto(id = "pax_2", type = "infant_without_seat"),
                    ),
                    identityRequired = false,
                    missingMessage = null,
                    missingFields = listOf("passport"),
                    profiles = emptyList(),
                    airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                    booking = BookingState.Idle,
                    backStack = rememberNavBackStack(Route.Passengers("off_0001")),
                    actions = PassengersActions.Noop,
                    scrollState = rememberScrollState(initial = 1550),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-passengers-creating", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106PassengersCreating() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                PassengersScreen(
                    passengers = listOf(adultPassenger()),
                    offerPassengers = listOf(OfferPassengerDto(id = "pax_1", type = "adult")),
                    identityRequired = false,
                    missingMessage = null,
                    missingFields = emptyList(),
                    profiles = emptyList(),
                    airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                    booking = BookingState.Loading,
                    backStack = rememberNavBackStack(Route.Passengers("off_0001")),
                    actions = PassengersActions.Noop,
                    scrollState = rememberScrollState(initial = 1000),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "107-passengers-continue", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107PassengersContinue() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                PassengersScreen(
                    passengers = listOf(adultPassenger()),
                    offerPassengers = listOf(OfferPassengerDto(id = "pax_1", type = "adult")),
                    identityRequired = false,
                    missingMessage = null,
                    missingFields = emptyList(),
                    profiles = emptyList(),
                    airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                    booking = BookingState.Idle,
                    backStack = rememberNavBackStack(Route.Passengers("off_0001")),
                    actions = PassengersActions.Noop,
                    scrollState = rememberScrollState(initial = 1000),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "108-payment-price-changed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108PaymentPriceChanged() {
        DynamicTheme(darkTheme = true) {
            PaymentScreen(
                offer = sampleOffer(),
                checkout = CheckoutState.Ready(
                    CheckoutDto(
                        totalAmount = "854.60",
                        currency = "USD",
                        priceChanged = true,
                        originalAmount = "824.60",
                    ),
                ),
                paying = false,
                actions = PaymentActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-payment-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109PaymentLoading() {
        DynamicTheme(darkTheme = true) {
            PaymentScreen(
                offer = sampleOffer(),
                checkout = CheckoutState.Loading,
                paying = false,
                actions = PaymentActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "110-confirmation-pending", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110ConfirmationPending() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = sampleTrip(status = TRIP_STATUS_PENDING_PAYMENT, checkoutExpiresAt = ""),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-confirmation-expired", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111ConfirmationExpired() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = sampleTrip(status = TRIP_STATUS_PENDING_PAYMENT, checkoutExpiresAt = PAST_INSTANT),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-confirmation-processing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112ConfirmationProcessing() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = sampleTrip(status = TRIP_STATUS_PROCESSING),
                poll = TripPollState.Polling,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "113-confirmation-partial", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113ConfirmationPartial() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = sampleTrip(status = TRIP_STATUS_PARTIAL),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "114-confirmation-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114ConfirmationFailed() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = sampleTrip(
                    status = TRIP_STATUS_FAILED,
                    failureMessage = "Airline could not issue the ticket.",
                ),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "115-confirmation-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115ConfirmationNotFound() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = null,
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "116-confirmation-unknown", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116ConfirmationUnknown() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = sampleTrip(status = "unrecognised"),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "117-order-detail-tickets", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117OrderDetailTickets() {
        DynamicTheme(darkTheme = true) {
            OrderDetailScreen(
                state = OrderDetailUiState(order = sampleOrder(ticketNumbers = listOf("027-2145678901"))),
                actions = OrderDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "118-order-detail-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118OrderDetailEmpty() {
        DynamicTheme(darkTheme = true) {
            OrderDetailScreen(
                state = OrderDetailUiState(order = null),
                actions = OrderDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "119-trips-statuses", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119TripsStatuses() {
        DynamicTheme(darkTheme = true) {
            TripsScreen(
                trips = listOf(
                    sampleTrip(orderId = "ord_1", ref = "K7QZ4M", route = "SFO → JFK", status = TRIP_STATUS_PENDING_PAYMENT),
                    sampleTrip(orderId = "ord_2", ref = "", route = "LAX → LHR", status = TRIP_STATUS_CANCELLED),
                ),
                hasLoaded = true,
                actions = TripsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "120-trips-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120TripsEmpty() {
        DynamicTheme(darkTheme = true) {
            TripsScreen(
                trips = emptyList(),
                hasLoaded = true,
                actions = TripsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "121-cancel-processing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121CancelProcessing() {
        DynamicTheme(darkTheme = true) {
            CancellationScreen(
                state = CancellationState(
                    quote = CancellationDto(
                        refundAmount = "380.00",
                        refundCurrency = "USD",
                        refundTo = "",
                        commitable = true,
                    ),
                    confirming = true,
                    polling = true,
                ),
                actions = CancellationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "122-cancel-done", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122CancelDone() {
        DynamicTheme(darkTheme = true) {
            CancellationScreen(
                state = CancellationState(
                    quote = CancellationDto(
                        refundAmount = "380.00",
                        refundCurrency = "USD",
                        refundTo = "",
                        commitable = true,
                    ),
                    done = true,
                ),
                actions = CancellationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "123-cancel-blocked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123CancelBlocked() {
        DynamicTheme(darkTheme = true) {
            CancellationScreen(
                state = CancellationState(quote = null),
                actions = CancellationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "124-change-options-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124ChangeOptionsA() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                val slice = sampleOrder().slices.first()
                ChangeScreen(
                    detail = OrderDetailState(order = sampleOrder()),
                    change = ChangeState(
                        requested = true,
                        checkoutUrl = "https://example.com/checkout",
                        polling = true,
                        pricingOfferId = "co_2",
                        price = ChangePriceDto(outcome = "refund", amount = "30.00", currency = "USD"),
                        offers = listOf(
                            ChangeOfferDto(
                                id = "co_1",
                                changeTotalAmount = "45.00",
                                changeTotalCurrency = "USD",
                                slices = listOf(slice),
                            ),
                            ChangeOfferDto(
                                id = "co_2",
                                changeTotalAmount = "-30.00",
                                changeTotalCurrency = "USD",
                                slices = listOf(slice),
                            ),
                        ),
                    ),
                    backStack = rememberNavBackStack(Route.Change("ord_0001")),
                    actions = ChangeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "125-change-options-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125ChangeOptionsB() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                val slice = sampleOrder().slices.first()
                ChangeScreen(
                    detail = OrderDetailState(order = sampleOrder()),
                    change = ChangeState(
                        requested = true,
                        confirming = true,
                        pricingOfferId = "co_3",
                        price = ChangePriceDto(outcome = "even", amount = "0.00", currency = "USD"),
                        offers = listOf(
                            ChangeOfferDto(
                                id = "co_3",
                                changeTotalAmount = "0.00",
                                changeTotalCurrency = "USD",
                                slices = listOf(slice),
                            ),
                            ChangeOfferDto(
                                id = "co_4",
                                changeTotalAmount = "",
                                changeTotalCurrency = "USD",
                                slices = listOf(slice),
                            ),
                        ),
                    ),
                    backStack = rememberNavBackStack(Route.Change("ord_0001")),
                    actions = ChangeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "126-change-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview126ChangeEmpty() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                ChangeScreen(
                    detail = OrderDetailState(order = sampleOrder()),
                    change = ChangeState(requested = true, offers = emptyList()),
                    backStack = rememberNavBackStack(Route.Change("ord_0001")),
                    actions = ChangeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "127-change-confirmed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview127ChangeConfirmed() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                ChangeScreen(
                    detail = OrderDetailState(order = sampleOrder()),
                    change = ChangeState(done = true),
                    backStack = rememberNavBackStack(Route.Change("ord_0001")),
                    actions = ChangeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "128-settings-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview128SettingsEmpty() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                frequentFlyers = emptyList(),
                airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                customers = emptyList(),
                customerError = null,
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "129-stay-results-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview129StayResultsEmpty() {
        DynamicTheme(darkTheme = true) {
            StayResultsScreen(
                place = "Paris",
                state = StaySearchState(hasSearched = true, results = emptyList()),
                actions = StayResultsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "130-stay-detail-fallback-room", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview130StayDetailFallbackRoom() {
        DynamicTheme(darkTheme = true) {
            StayDetailScreen(
                searchResultId = "acc_0001",
                name = "Hôtel Saint-Germain",
                state = StayRatesState(
                    rates = StayRatesDto(
                        name = "Hôtel Saint-Germain",
                        rating = 4,
                        reviewScore = 8.7,
                        address = "12 Rue de Vaugirard, 75006 Paris",
                        rooms = listOf(
                            StayRoomDto(
                                name = "",
                                rates = listOf(
                                    StayRateDto(
                                        id = "rate_1",
                                        boardType = "",
                                        totalAmount = "164.00",
                                        totalCurrency = "EUR",
                                        cancellation = "Free cancellation",
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                actions = StayDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "131-stay-guests-booking", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview131StayGuestsBooking() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                StayGuestsScreen(
                    booking = StayBookingState.Loading,
                    amount = "744.00",
                    currency = "EUR",
                    paying = false,
                    backStack = rememberNavBackStack(Route.StayGuests("rate_1")),
                    actions = StayGuestsActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "132-snackbar-wallet-opened", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview132SnackbarWalletOpened() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ConfirmationScreen(
                    trip = sampleTrip(),
                    poll = TripPollState.Idle,
                    checkout = CheckoutState.Idle,
                    paying = false,
                    actions = ConfirmationActions.Noop,
                )
                Snackbar(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    Text(stringResource(R.string.wallet_pass_opened))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "133-snackbar-wallet-shared", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview133SnackbarWalletShared() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ConfirmationScreen(
                    trip = sampleTrip(),
                    poll = TripPollState.Idle,
                    checkout = CheckoutState.Idle,
                    paying = false,
                    actions = ConfirmationActions.Noop,
                )
                Snackbar(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    Text(stringResource(R.string.wallet_pass_shared))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "134-snackbar-wallet-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview134SnackbarWalletFailed() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ConfirmationScreen(
                    trip = sampleTrip(),
                    poll = TripPollState.Idle,
                    checkout = CheckoutState.Idle,
                    paying = false,
                    actions = ConfirmationActions.Noop,
                )
                Snackbar(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    Text(stringResource(R.string.wallet_pass_failed))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "135-snackbar-payment-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview135SnackbarPaymentUnavailable() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                PaymentScreen(
                    offer = sampleOffer(),
                    checkout = CheckoutState.Ready(CheckoutDto(totalAmount = "824.60", currency = "USD")),
                    paying = false,
                    actions = PaymentActions.Noop,
                )
                Snackbar(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    Text(stringResource(R.string.payment_unavailable))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "136-snackbar-contacts-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview136SnackbarContactsUnavailable() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                Box(Modifier.fillMaxSize()) {
                    PassengersScreen(
                        passengers = listOf(adultPassenger()),
                        offerPassengers = listOf(OfferPassengerDto(id = "pax_1", type = "adult")),
                        identityRequired = false,
                        missingMessage = null,
                        missingFields = emptyList(),
                        profiles = emptyList(),
                        airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                        booking = BookingState.Idle,
                        backStack = rememberNavBackStack(Route.Passengers("off_0001")),
                        actions = PassengersActions.Noop,
                        canImportContacts = true,
                    )
                    Snackbar(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                        Text(stringResource(R.string.contact_picker_unavailable))
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "137-confirmation-cancelled", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview137ConfirmationCancelled() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = sampleTrip(status = TRIP_STATUS_CANCELLED),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }
}
