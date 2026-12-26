package com.vayunmathur.travel.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full deterministic booking flows E2E over `travelTransport`:
 * - One-way flights: search → results sort/filter → offer review → passengers
 *   (saved profile prefill + DOB picker) → ancillaries (baggage stepper, extra
 *   switch, seat map selection) → payment (price-changed accept gate).
 * - Round-trip flights: search → outbound expand → return pick → fare select →
 *   offer review (both Outbound and Return slices).
 * - Stays: search → results → detail (rooms/rates) → guest details validation.
 */
@RunWith(AndroidJUnit4::class)
class TravelBookingFlowsE2eTest {

    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun oneWayFlightBooking_resultsFilterReviewPassengersAncillariesSeatsAndPayment() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertCustomer(TravelE2eFixtures.sampleCustomer())
        }
        TravelE2eFixtures.installFullTransport(priceChanged = true)
        val device = TravelE2eHarness.launchApp()

        // One-way search SFO -> JFK.
        TravelE2eHarness.clickText(device, "Round trip")
        TravelE2eHarness.clickText(device, "One-way")
        TravelE2eHarness.pickAirportSuggestion(device, "From", "SFO", "SFO · San Francisco")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "JFK", "JFK · New York")
        TravelE2eHarness.pickSingleDate(device, "Depart", future = true, confirm = true)
        TravelE2eHarness.clickText(device, "Search flights")

        // FlightResultsScreen: verify both offers, sort chips, and stop filter chips.
        TravelE2eHarness.waitText(device, "SFO → JFK")
        TravelE2eHarness.waitText(device, "Alaska Airlines")
        TravelE2eHarness.waitText(device, "British Airways")
        TravelE2eHarness.clickText(device, "Cheapest")
        TravelE2eHarness.clickText(device, "Fastest")
        TravelE2eHarness.clickText(device, "Nonstop")
        TravelE2eHarness.waitGone(device, "British Airways")
        TravelE2eHarness.waitText(device, "Alaska Airlines")
        TravelE2eHarness.clickText(device, "Any stops")
        TravelE2eHarness.waitText(device, "British Airways")

        // OfferReviewScreen: verify fare policies and total, then Continue.
        TravelE2eHarness.clickText(device, "Alaska Airlines")
        TravelE2eHarness.waitText(device, "Review flight")
        TravelE2eHarness.waitText(device, "Economy Classic")
        TravelE2eHarness.scrollToText(device, "Fare policies")
        TravelE2eHarness.waitTextContains(device, "Refundable with $30 fee")
        TravelE2eHarness.scrollToText(device, "$250")
        TravelE2eHarness.clickText(device, "Continue")

        // PassengersScreen: prefill from saved profile, set title/gender/DOB, create trip.
        TravelE2eHarness.waitText(device, "Passengers")
        TravelE2eHarness.waitText(device, "Prefill from a saved profile")
        TravelE2eHarness.clickText(device, "Alex Morgan")
        TravelE2eHarness.clickText(device, "Mr")
        TravelE2eHarness.pickSingleDate(device, "Date of birth", future = false, confirm = true)
        TravelE2eHarness.clickText(device, "Male")
        TravelE2eHarness.clickText(device, "Continue to extras")

        // AncillariesScreen: add baggage, toggle priority boarding, pick seat 12A.
        TravelE2eHarness.waitText(device, "Add extras")
        TravelE2eHarness.waitText(device, "Checked bag 23kg")
        TravelE2eHarness.clickDesc(device, "Increase Checked bag 23kg")
        TravelE2eHarness.clickText(device, "Priority boarding")
        TravelE2eHarness.scrollToText(device, "Choose")
        TravelE2eHarness.clickText(device, "Choose")

        // SeatMapScreen: verify legend, select available seat 12A, tap Done.
        TravelE2eHarness.waitText(device, "Choose seats")
        TravelE2eHarness.waitText(device, "Available")
        TravelE2eHarness.waitText(device, "Selected")
        TravelE2eHarness.waitText(device, "Taken")
        TravelE2eHarness.clickDescContains(device, "Seat 12A, available")
        TravelE2eHarness.waitDesc(device, "Seat 12A")
        TravelE2eHarness.clickText(device, "Done")

        // Back on AncillariesScreen: chosen seat reflected, extras total = $35 + $18 + $15 = $68.
        TravelE2eHarness.waitText(device, "Add extras")
        TravelE2eHarness.scrollToText(device, "Seats: 12A")
        TravelE2eHarness.waitText(device, "Change")
        TravelE2eHarness.scrollToText(device, "$68")
        TravelE2eHarness.clickText(device, "Continue to checkout")

        // PaymentScreen: priceChanged requires checking Accept new price before Pay securely enables.
        TravelE2eHarness.waitText(device, "Payment")
        TravelE2eHarness.waitText(device, "Total due")
        TravelE2eHarness.waitText(device, "$340")
        TravelE2eHarness.waitText(device, "Price changed")
        TravelE2eHarness.waitText(device, "$318")
        TravelE2eHarness.assertButtonEnabled(device, "Pay securely", expectedEnabled = false)

        TravelE2eHarness.clickText(device, "Accept new price")
        TravelE2eHarness.assertButtonEnabled(device, "Pay securely", expectedEnabled = true)
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun roundTripFlightFlow_outboundExpandReturnSelectFareSelectAndReview() {
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.pickAirportSuggestion(device, "From", "LON", "LON · London")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "NYC", "NYC · New York")
        TravelE2eHarness.pickDateRange(device, "Depart", confirm = true)
        TravelE2eHarness.clickText(device, "Search flights")

        // Step 1 of 2: OutboundSelectScreen expands outbound card into return options.
        TravelE2eHarness.waitText(device, "Choose flights")
        TravelE2eHarness.waitText(device, "Step 1 of 2")
        TravelE2eHarness.waitText(device, "1 return flight")
        assertNull(device.findObject(By.textContains("JFK → LHR")))
        TravelE2eHarness.clickText(device, "1 return flight")
        TravelE2eHarness.waitTextContains(device, "JFK → LHR")
        TravelE2eHarness.clickTextContains(device, "JFK → LHR")

        // Step 2 of 2: FareSelectScreen lists both fare brands; tap Economy Flex.
        TravelE2eHarness.waitText(device, "Choose fare")
        TravelE2eHarness.waitText(device, "Step 2 of 2")
        TravelE2eHarness.waitText(device, "Economy Basic")
        TravelE2eHarness.waitText(device, "Economy Flex")
        TravelE2eHarness.clickText(device, "Economy Flex")

        // OfferReviewScreen displays both Outbound and Return legs.
        TravelE2eHarness.waitText(device, "Review flight")
        TravelE2eHarness.waitText(device, "Outbound")
        TravelE2eHarness.scrollToText(device, "Return")
        TravelE2eHarness.scrollToText(device, "$620")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun staysFlow_searchResultsDetailRateAndGuestsFormValidation() {
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "Stays")
        TravelE2eHarness.waitText(device, "Search hotels")
        TravelE2eHarness.fillLabeledField(device, "Destination or hotel", "Paris")
        TravelE2eHarness.clickText(device, "Paris, France")
        TravelE2eHarness.pickDateRange(device, "Check-in", confirm = true)
        TravelE2eHarness.clickText(device, "Search hotels")

        // StayResultsScreen -> StayDetailScreen.
        TravelE2eHarness.waitText(device, "Hotels in Paris, France")
        TravelE2eHarness.waitText(device, "Hotel Lumiere Paris")
        TravelE2eHarness.clickText(device, "Hotel Lumiere Paris")

        TravelE2eHarness.waitText(device, "12 Rue de Rivoli, Paris")
        TravelE2eHarness.scrollToText(device, "Deluxe King")
        TravelE2eHarness.waitText(device, "Free cancellation")
        TravelE2eHarness.clickText(device, "Breakfast")

        // StayGuestsScreen: button disabled until required fields are completed.
        TravelE2eHarness.waitText(device, "Guest details")
        TravelE2eHarness.waitText(device, "$185")
        TravelE2eHarness.scrollToText(device, "Continue to payment")
        TravelE2eHarness.assertButtonEnabled(device, "Continue to payment", expectedEnabled = false)

        TravelE2eHarness.fillLabeledField(device, "Given name", "Alex")
        TravelE2eHarness.fillLabeledField(device, "Family name", "Morgan")
        TravelE2eHarness.pickSingleDate(device, "Date of birth", future = false, confirm = true)
        TravelE2eHarness.fillLabeledField(device, "Email", "alex@example.com")
        TravelE2eHarness.fillLabeledField(device, "Phone (e.g. +14155550123)", "+14155550123")
        TravelE2eHarness.scrollToText(device, "Continue to payment")
        TravelE2eHarness.assertButtonEnabled(device, "Continue to payment", expectedEnabled = true)
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
