package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.data.FrequentFlyer
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.network.AirlineDto
import com.vayunmathur.travel.network.BaggageDto
import com.vayunmathur.travel.network.CancellationDto
import com.vayunmathur.travel.network.ConditionsDto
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
import com.vayunmathur.travel.network.StaySearchResultDto
import com.vayunmathur.travel.network.TripAncillariesDto
import com.vayunmathur.travel.platform.AncillariesActions
import com.vayunmathur.travel.platform.AncillariesState
import com.vayunmathur.travel.platform.BookingState
import com.vayunmathur.travel.platform.CancellationActions
import com.vayunmathur.travel.platform.CancellationState
import com.vayunmathur.travel.platform.ChangeActions
import com.vayunmathur.travel.platform.ChangeState
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.network.CheckoutDto
import com.vayunmathur.travel.platform.ConfirmationActions
import com.vayunmathur.travel.platform.FareSelectActions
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
import com.vayunmathur.travel.platform.StayConfirmationActions
import com.vayunmathur.travel.platform.StayDetailActions
import com.vayunmathur.travel.platform.StayGuestsActions
import com.vayunmathur.travel.platform.StayRatesState
import com.vayunmathur.travel.platform.StayResultsActions
import com.vayunmathur.travel.platform.StaySearchState
import com.vayunmathur.travel.platform.TripPollState
import com.vayunmathur.travel.platform.TripsActions
import com.vayunmathur.travel.ui.dialogs.DatePickerDialogContent
import com.vayunmathur.travel.ui.dialogs.DateRangeDialogContent
import com.vayunmathur.travel.ui.dialogs.PassengerPickerDialogContent

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/** The segment the seat map belongs to; seat selections are keyed by `"segmentId|designator"`. */
private const val SEGMENT = "seg_0000AaBbCc"

/**
 * Store listing images for `:travel`. See `common-conventions-preview-metadata`.
 *
 * Coverage: every route has a capture, named `<n>-<route-kebab>` — the two
 * home tabs, each booking step, the stays flow, trips, settings, and the
 * date/date-range/passenger dialog routes.
 *
 * Everything is a literal DTO. That matters more here than in the other apps, because every
 * one of these screens is normally filled by a live flight search:
 *
 *  - No logo or photo URLs. Layoutlib has no network, and both `AirlineLogo` and the stay
 *    card fall back cleanly to a badge / no image when the URL is blank.
 *  - No `expiresAt` on the offers. The price-hold banner counts down from `Clock.System.now()`,
 *    which would make the rendered PNG depend on when it was rendered.
 *  - Dates are fixed and in the future, so the images stay stable across re-renders.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…).
 */
class MetadataPreviews {

    // --- Sample data builders ------------------------------------------------

    /** One nonstop-or-not SFO→JFK offer, carrying only what the offer card draws. */
    private fun offer(
        id: String,
        airline: String,
        iata: String,
        flightNumber: String,
        departureAt: String,
        arrivalAt: String,
        durationMinutes: Long,
        stops: Long,
        fareBrand: String,
        amount: String,
        refundable: Boolean = false,
    ) = OfferDto(
        offerId = id,
        totalAmount = amount,
        currency = "USD",
        owner = airline,
        ownerIata = iata,
        fareBrand = fareBrand,
        conditions = ConditionsDto(
            refundBeforeDeparture = PenaltyRuleDto(allowed = refundable),
            changeBeforeDeparture = PenaltyRuleDto(allowed = true),
        ),
        slices = listOf(
            SliceDto(
                id = "sli_$id",
                origin = "SFO",
                destination = "JFK",
                departureAt = departureAt,
                arrivalAt = arrivalAt,
                durationMinutes = durationMinutes,
                stops = stops,
                segments = listOf(
                    SegmentDto(
                        id = "seg_$id",
                        carrier = airline,
                        carrierIata = iata,
                        flightNumber = flightNumber,
                        origin = "SFO",
                        destination = "JFK",
                        departureAt = departureAt,
                        arrivalAt = arrivalAt,
                        baggages = listOf(
                            BaggageDto(type = "carry_on", quantity = 1),
                            BaggageDto(type = "checked", quantity = 1),
                        ),
                    ),
                ),
            ),
        ),
    )

    /** One seat. A null [price] renders the chip without a price line, i.e. included. */
    private fun seat(designator: String, price: String?, available: Boolean = true) = SeatElementDto(
        type = "seat",
        designator = designator,
        available = available,
        serviceId = "ase_$designator",
        totalAmount = price,
        totalCurrency = "USD",
    )

    /** A 3-3 row: seats ABC, the aisle, then seats DEF. */
    private fun seatRow(number: Int, taken: Set<String> = emptySet(), price: String? = "24.00") =
        SeatRowDto(
            sections = listOf("ABC", "DEF").map { letters ->
                SeatSectionDto(
                    elements = letters.map { letter ->
                        val designator = "$number$letter"
                        seat(designator, price, available = designator !in taken)
                    },
                )
            },
        )

    /** A row with no seats in it, drawn as a band spanning each section. */
    private fun exitRow() = SeatRowDto(
        sections = List(2) { SeatSectionDto(elements = listOf(SeatElementDto(type = "exit_row"))) },
    )


    // --- Shared fixtures -------------------------------------------------------

    private fun bookedTrip() = BookedTrip(
        orderId = "ord_0000AaBbCc",
        bookingReference = "K7QZ4M",
        route = "SFO → JFK",
        departDate = "2027-06-24",
        amount = "824.60",
        currency = "USD",
        status = "confirmed",
        tripId = "ord_0000AaBbCc",
        createdAt = 1785566534600,
    )

    private fun orderDetail() = OrderDetailDto(
        orderId = "ord_0000AaBbCc",
        bookingReference = "K7QZ4M",
        totalAmount = "824.60",
        currency = "USD",
        status = "confirmed",
        paymentStatus = "paid",
        passengerNames = listOf("Jane Ashworth", "Tom Ashworth"),
        slices = listOf(
            SliceDto(
                id = "sli_out", origin = "SFO", destination = "JFK",
                departureAt = "2027-06-24T07:15:00", arrivalAt = "2027-06-24T15:50:00",
                durationMinutes = 335,
                segments = listOf(
                    SegmentDto(
                        id = "seg_out", carrier = "Alaska Airlines", carrierIata = "AS",
                        flightNumber = "AS 6", origin = "SFO", destination = "JFK",
                        departureAt = "2027-06-24T07:15:00", arrivalAt = "2027-06-24T15:50:00",
                    ),
                ),
            ),
            SliceDto(
                id = "sli_ret", origin = "JFK", destination = "SFO",
                departureAt = "2027-07-02T17:30:00", arrivalAt = "2027-07-02T21:05:00",
                durationMinutes = 395,
                segments = listOf(
                    SegmentDto(
                        id = "seg_ret", carrier = "Alaska Airlines", carrierIata = "AS",
                        flightNumber = "AS 15", origin = "JFK", destination = "SFO",
                        departureAt = "2027-07-02T17:30:00", arrivalAt = "2027-07-02T21:05:00",
                    ),
                ),
            ),
        ),
    )

    private fun offers() = listOf(
        offer(
            id = "0001", airline = "Alaska Airlines", iata = "AS", flightNumber = "AS 6",
            departureAt = "2027-06-24T07:15:00", arrivalAt = "2027-06-24T15:50:00",
            durationMinutes = 335, stops = 0, fareBrand = "Main", amount = "412.30",
        ),
        offer(
            id = "0002", airline = "JetBlue", iata = "B6", flightNumber = "B6 916",
            departureAt = "2027-06-24T08:40:00", arrivalAt = "2027-06-24T17:19:00",
            durationMinutes = 339, stops = 0, fareBrand = "Blue", amount = "438.00",
        ),
        offer(
            id = "0003", airline = "Delta", iata = "DL", flightNumber = "DL 410",
            departureAt = "2027-06-24T11:05:00", arrivalAt = "2027-06-24T19:35:00",
            durationMinutes = 330, stops = 0, fareBrand = "Main", amount = "466.80",
            refundable = true,
        ),
        offer(
            id = "0004", airline = "United", iata = "UA", flightNumber = "UA 2118",
            departureAt = "2027-06-24T06:00:00", arrivalAt = "2027-06-24T17:24:00",
            durationMinutes = 444, stops = 1, fareBrand = "Basic", amount = "329.20",
        ),
    )

    /** An offer carrying a return slice too, for the round-trip steps. */
    private fun roundTripOffer() = offer(
        id = "0001", airline = "Alaska Airlines", iata = "AS", flightNumber = "AS 6",
        departureAt = "2027-06-24T07:15:00", arrivalAt = "2027-06-24T15:50:00",
        durationMinutes = 335, stops = 0, fareBrand = "Main", amount = "824.60",
    ).let { outbound ->
        outbound.copy(
            passengers = listOf(OfferPassengerDto(id = "pax_1", type = "adult")),
            slices = outbound.slices + SliceDto(
                id = "sli_ret", origin = "JFK", destination = "SFO",
                departureAt = "2027-07-02T17:30:00", arrivalAt = "2027-07-02T21:05:00",
                durationMinutes = 395, stops = 0,
                segments = listOf(
                    SegmentDto(
                        id = "seg_ret", carrier = "Alaska Airlines", carrierIata = "AS",
                        flightNumber = "AS 15", origin = "JFK", destination = "SFO",
                        departureAt = "2027-07-02T17:30:00", arrivalAt = "2027-07-02T21:05:00",
                        baggages = listOf(BaggageDto(type = "carry_on", quantity = 1)),
                    ),
                ),
            ),
        )
    }

    private fun stayResults() = listOf(
        StaySearchResultDto(
            id = "acc_0001", name = "Hôtel Saint-Germain", rating = 4, reviewScore = 8.7,
            address = "12 Rue de Vaugirard, 75006 Paris",
            amenities = listOf("Wi-Fi", "Breakfast", "Air conditioning", "24h reception"),
            cheapestAmount = "186.00", cheapestCurrency = "EUR",
        ),
        StaySearchResultDto(
            id = "acc_0002", name = "Grand Hôtel Opéra", rating = 5, reviewScore = 9.1,
            address = "2 Boulevard des Capucines, 75009 Paris",
            amenities = listOf("Wi-Fi", "Spa", "Pool", "Fitness centre"),
            cheapestAmount = "324.00", cheapestCurrency = "EUR",
        ),
        StaySearchResultDto(
            id = "acc_0003", name = "Le Marais Boutique", rating = 3, reviewScore = 8.2,
            address = "9 Rue de Bretagne, 75003 Paris",
            amenities = listOf("Wi-Fi", "Bar", "Pet friendly"),
            cheapestAmount = "142.50", cheapestCurrency = "EUR",
        ),
    )

    // --- Previews --------------------------------------------------------------

    @PreviewTest
    @Preview(name = "1-flights-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1FlightsHome() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                HomeScreen(
                    isStays = false,
                    flightForm = FlightFormState(
                        origin = "SFO", originText = "SFO · San Francisco",
                        destination = "JFK", destinationText = "JFK · New York",
                        depart = "2027-06-24", returnDate = "2027-07-02",
                    ),
                    stayForm = StayFormState(),
                    recents = listOf(
                        RecentSearch(vertical = "FLIGHTS", label = "SFO → JFK", origin = "SFO", destination = "JFK", depart = "2027-06-24"),
                    ),
                    trips = listOf(bookedTrip()),
                    backStack = rememberNavBackStack(Route.FlightsHome),
                    autocomplete = { emptyList() },
                    staySuggestions = { emptyList() },
                    actions = HomeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "2-stays-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2StaysHome() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                HomeScreen(
                    isStays = true,
                    flightForm = FlightFormState(),
                    stayForm = StayFormState(
                        place = "Paris", placeText = "Paris",
                        checkIn = "2027-06-24", checkOut = "2027-06-28",
                    ),
                    recents = emptyList(),
                    trips = emptyList(),
                    backStack = rememberNavBackStack(Route.StaysHome),
                    autocomplete = { emptyList() },
                    staySuggestions = { emptyList() },
                    actions = HomeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "3-flight-results", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3FlightResults() {
        DynamicTheme(darkTheme = true) {
            FlightResultsScreen(
                title = "SFO → JFK",
                state = FlightResultsState(
                    hasSearched = true,
                    offerRequestId = "orq_0000AaBbCc",
                    allOffers = offers(),
                ),
                actions = FlightResultsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-offer-review", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4OfferReview() {
        DynamicTheme(darkTheme = true) {
            OfferReviewScreen(
                offerId = "off_0001",
                state = OfferReviewState(offer = roundTripOffer()),
                airlineName = { it },
                actions = OfferReviewActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-outbound-select", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5OutboundSelect() {
        DynamicTheme(darkTheme = true) {
            OutboundSelectScreen(
                state = PartialFlowState(allOffers = listOf(roundTripOffer())),
                actions = OutboundSelectActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-fare-select", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6FareSelect() {
        DynamicTheme(darkTheme = true) {
            FareSelectScreen(
                state = PartialFlowState(offers = listOf(roundTripOffer())),
                actions = FareSelectActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-ancillaries", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Ancillaries() {
        DynamicTheme(darkTheme = true) {
            AncillariesScreen(
                state = AncillariesState(
                    ancillaries = TripAncillariesDto(
                        services = listOf(
                            ServiceDto(id = "svc_bag", type = "baggage", title = "Checked bag 23 kg", totalAmount = "35.00", totalCurrency = "USD", maxQuantity = 2),
                            ServiceDto(id = "svc_priority", type = "priority", title = "Priority boarding", totalAmount = "18.00", totalCurrency = "USD", maxQuantity = 1),
                        ),
                    ),
                ),
                offer = roundTripOffer(),
                selectedBaggage = mapOf("svc_bag" to 1L),
                selectedExtras = emptyMap(),
                selectedSeats = emptyMap(),
                actions = AncillariesActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-seat-map", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8SeatMap() {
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
                                seatRow(10, taken = setOf("10B", "10C")),
                                seatRow(11, taken = setOf("11E")),
                                seatRow(12, taken = setOf("12A", "12F")),
                                exitRow(),
                                seatRow(14, price = "38.00"),
                                seatRow(15, taken = setOf("15C", "15D")),
                                seatRow(16),
                                seatRow(17, taken = setOf("17A"), price = null),
                                seatRow(18, price = null),
                                seatRow(19, taken = setOf("19B", "19E", "19F"), price = null),
                            ),
                        ),
                    ),
                ),
                selectedSeats = mapOf(
                    "$SEGMENT|pax_1" to seat("14C", "38.00"),
                    "$SEGMENT|pax_2" to seat("14D", "38.00"),
                ),
                actions = SeatMapActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-passengers", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9Passengers() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                PassengersScreen(
                    passengers = listOf(
                        PassengerInputDto(
                            id = "pax_1", title = "ms", givenName = "Jane", familyName = "Ashworth",
                            bornOn = "1990-05-17", gender = "f",
                            email = "jane@example.com", phoneNumber = "+14155550123",
                        ),
                    ),
                    offerPassengers = listOf(OfferPassengerDto(id = "pax_1", type = "adult")),
                    identityRequired = false,
                    missingMessage = null,
                    missingFields = emptyList(),
                    profiles = listOf(
                        Customer(id = "cus_1", email = "jane@example.com", givenName = "Jane", familyName = "Ashworth", phoneNumber = "+14155550123"),
                    ),
                    airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                    booking = BookingState.Idle,
                    backStack = rememberNavBackStack(Route.Passengers("off_0001")),
                    actions = PassengersActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "10-payment", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Payment() {
        DynamicTheme(darkTheme = true) {
            PaymentScreen(
                offer = roundTripOffer(),
                checkout = CheckoutState.Ready(
                    CheckoutDto(totalAmount = "824.60", currency = "USD"),
                ),
                paying = false,
                actions = PaymentActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-confirmation", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11Confirmation() {
        DynamicTheme(darkTheme = true) {
            ConfirmationScreen(
                trip = bookedTrip(),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = ConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "12-order-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12OrderDetail() {
        DynamicTheme(darkTheme = true) {
            OrderDetailScreen(
                state = OrderDetailUiState(order = orderDetail()),
                actions = OrderDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "13-cancel", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13Cancel() {
        DynamicTheme(darkTheme = true) {
            CancellationScreen(
                state = CancellationState(
                    quote = CancellationDto(
                        refundAmount = "380.00", refundCurrency = "USD",
                        refundTo = "Visa •• 4242", penaltyAmount = "32.30", commitable = true,
                    ),
                ),
                actions = CancellationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "14-change", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14Change() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                ChangeScreen(
                    detail = OrderDetailState(order = orderDetail()),
                    change = ChangeState(),
                    backStack = rememberNavBackStack(Route.Change("ord_0000AaBbCc")),
                    actions = ChangeActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "15-stay-results", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15StayResults() {
        DynamicTheme(darkTheme = true) {
            StayResultsScreen(
                place = "Paris",
                state = StaySearchState(hasSearched = true, results = stayResults()),
                actions = StayResultsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "16-stay-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview16StayDetail() {
        DynamicTheme(darkTheme = true) {
            StayDetailScreen(
                searchResultId = "acc_0001",
                name = "Hôtel Saint-Germain",
                state = StayRatesState(
                    rates = StayRatesDto(
                        name = "Hôtel Saint-Germain", rating = 4, reviewScore = 8.7,
                        address = "12 Rue de Vaugirard, 75006 Paris",
                        amenities = listOf("Wi-Fi", "Breakfast", "Air conditioning"),
                        description = "A quiet left-bank hotel two streets from the Jardin du Luxembourg.",
                        checkInTime = "15:00", checkOutTime = "11:00",
                        rooms = listOf(
                            StayRoomDto(
                                name = "Double room",
                                rates = listOf(
                                    StayRateDto(id = "rate_1", boardType = "breakfast", totalAmount = "186.00", totalCurrency = "EUR", cancellation = "Free cancellation"),
                                    StayRateDto(id = "rate_2", boardType = "room only", totalAmount = "164.00", totalCurrency = "EUR", cancellation = "Non-refundable"),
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
    @Preview(name = "17-stay-guests", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview17StayGuests() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                StayGuestsScreen(
                    booking = StayBookingState.Idle,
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
    @Preview(name = "18-stay-confirmation", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview18StayConfirmation() {
        DynamicTheme(darkTheme = true) {
            StayConfirmationScreen(
                trip = bookedTrip().copy(type = "stay", route = "Hôtel Saint-Germain"),
                poll = TripPollState.Idle,
                checkout = CheckoutState.Idle,
                paying = false,
                actions = StayConfirmationActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "19-trips", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview19Trips() {
        DynamicTheme(darkTheme = true) {
            TripsScreen(
                trips = listOf(
                    bookedTrip(),
                    bookedTrip().copy(orderId = "ord_2", route = "Hôtel Saint-Germain", type = "stay", amount = "744.00", currency = "EUR"),
                ),
                hasLoaded = true,
                actions = TripsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "20-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview20Settings() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                frequentFlyers = listOf(
                    FrequentFlyer(airlineIata = "AS", accountNumber = "701234567", airlineName = "Alaska Airlines"),
                ),
                airlines = listOf(AirlineDto(name = "Alaska Airlines", iataCode = "AS")),
                customers = listOf(
                    Customer(id = "cus_1", email = "jane@example.com", givenName = "Jane", familyName = "Ashworth", phoneNumber = "+14155550123"),
                ),
                customerError = null,
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "21-date-picker-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview21DatePickerDialog() {
        DynamicTheme(darkTheme = true) {
            DatePickerDialogContent(
                initialDate = "2027-06-24",
                minDate = "2027-06-01",
                maxDate = null,
                onDismiss = {},
                onConfirm = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "22-date-range-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview22DateRangeDialog() {
        DynamicTheme(darkTheme = true) {
            DateRangeDialogContent(
                startLabel = "Depart",
                endLabel = "Return",
                start = "2027-06-24",
                end = "2027-07-02",
                minDate = "2027-06-01",
                allowSameDay = true,
                onDismiss = {},
                onConfirm = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "23-passenger-picker-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview23PassengerPickerDialog() {
        DynamicTheme(darkTheme = true) {
            PassengerPickerDialogContent(
                mix = PassengerMix(adults = 2, childAges = listOf(8)),
                onDone = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "24-flight-results-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview24Expanded() {
        DynamicTheme(darkTheme = true) {
            // Expanded windows keep the flight results visible while the selected
            // booking's order detail opens beside them instead of covering them.
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    FlightResultsScreen(
                        title = "SFO → JFK",
                        state = FlightResultsState(
                            hasSearched = true,
                            offerRequestId = "orq_0000AaBbCc",
                            allOffers = offers(),
                        ),
                        actions = FlightResultsActions.Noop,
                    )
                }
                Box(Modifier.weight(0.6f).fillMaxHeight()) {
                    OrderDetailScreen(
                        state = OrderDetailUiState(order = orderDetail()),
                        actions = OrderDetailActions.Noop,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "25-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview25Loading() {
        DynamicTheme(darkTheme = true) {
            TravelLoadingScreen(onOpenSettings = {})
        }
    }
}
