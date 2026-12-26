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
 * Seeded trips, confirmation, order detail (itinerary), cancellation (abort &
 * confirm), flight change, stay confirmation, pending-payment states, and
 * recent searches (re-run & Clear) E2E.
 */
@RunWith(AndroidJUnit4::class)
class TravelTripsAndServicingE2eTest {

    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun seededTrips_homeOverflowAndTripsHub_rendersAllTripStatuses() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertBookedTrip(TravelE2eFixtures.confirmedFlightTrip())
            repo.upsertBookedTrip(TravelE2eFixtures.confirmedStayTrip())
            repo.upsertBookedTrip(TravelE2eFixtures.pendingFlightTrip(expired = false))
            repo.upsertBookedTrip(TravelE2eFixtures.cancelledFlightTrip())
        }
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        // Home shows My trips action, 3 summary cards, and the >3 overflow link.
        TravelE2eHarness.waitText(device, "My trips")
        TravelE2eHarness.scrollToText(device, "See all 4 trips")
        TravelE2eHarness.clickText(device, "See all 4 trips")

        // TripsScreen lists all 4 seeded trips with status chips and refresh affordance.
        TravelE2eHarness.waitText(device, "My trips")
        TravelE2eHarness.waitText(device, "LHR → JFK")
        TravelE2eHarness.waitText(device, "Hotel Lumiere")
        TravelE2eHarness.scrollToText(device, "SFO → NRT")
        TravelE2eHarness.waitText(device, "Payment due")
        TravelE2eHarness.waitDesc(device, "Refresh SFO → NRT")
        TravelE2eHarness.scrollToText(device, "BOS → ORD")
        TravelE2eHarness.waitText(device, "Cancelled")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun confirmedFlightTrip_confirmationAndOrderDetailItinerary_showsAllDetails() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertBookedTrip(TravelE2eFixtures.confirmedFlightTrip())
        }
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        // Open confirmed flight from Home summary card -> ConfirmationScreen.
        TravelE2eHarness.scrollToText(device, "LHR → JFK")
        TravelE2eHarness.clickText(device, "LHR → JFK")

        TravelE2eHarness.waitText(device, "Booking confirmed")
        TravelE2eHarness.waitText(device, "You're booked!")
        TravelE2eHarness.waitText(device, "REF884")
        TravelE2eHarness.waitText(device, "LHR → JFK")
        TravelE2eHarness.waitText(device, "$420")
        TravelE2eHarness.waitText(device, "Confirmed")
        TravelE2eHarness.scrollToText(device, "Add to Wallet")
        TravelE2eHarness.assertButtonEnabled(device, "Add to Wallet", expectedEnabled = true)

        // Open full itinerary -> OrderDetailScreen.
        TravelE2eHarness.clickText(device, "View full itinerary")
        TravelE2eHarness.waitText(device, "Order")
        TravelE2eHarness.waitText(device, "REF884")
        TravelE2eHarness.waitText(device, "Alex Morgan")
        TravelE2eHarness.waitText(device, "125-9876543210")
        TravelE2eHarness.scrollToText(device, "Itinerary")
        TravelE2eHarness.waitTextContains(device, "British Airways 117")
        TravelE2eHarness.scrollToText(device, "Add to Wallet")
        TravelE2eHarness.scrollToText(device, "Change flights")
        TravelE2eHarness.scrollToText(device, "Cancel order")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun cancelOrder_backKeepsConfirmed_confirmMarksTripCancelled() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertBookedTrip(TravelE2eFixtures.confirmedFlightTrip())
        }
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "My trips")
        TravelE2eHarness.clickText(device, "LHR → JFK")
        TravelE2eHarness.clickText(device, "View full itinerary")
        TravelE2eHarness.waitText(device, "REF884")

        // Open Cancel order, verify quote, then Back out without confirming.
        TravelE2eHarness.clickText(device, "Cancel order")
        TravelE2eHarness.waitText(device, "Cancel this order?")
        TravelE2eHarness.waitText(device, "$390")
        TravelE2eHarness.waitText(device, "$30")
        TravelE2eHarness.navigateBack(device)
        TravelE2eHarness.waitText(device, "Order")
        TravelE2eHarness.scrollToText(device, "Confirmed")

        // Re-open Cancel order and confirm cancellation.
        TravelE2eHarness.clickText(device, "Cancel order")
        TravelE2eHarness.waitText(device, "Cancel this order?")
        TravelE2eHarness.clickText(device, "Confirm cancellation")
        TravelE2eHarness.waitText(device, "Order cancelled")
        TravelE2eHarness.waitTextContains(device, "$390")
        TravelE2eHarness.clickText(device, "Done")

        // Back on My trips: the trip now carries the persisted Cancelled chip.
        TravelE2eHarness.waitText(device, "My trips")
        TravelE2eHarness.waitText(device, "LHR → JFK")
        TravelE2eHarness.waitText(device, "Cancelled")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun changeFlights_pickNewDatePriceAndConfirm_updatesStoredTrip() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertBookedTrip(TravelE2eFixtures.confirmedFlightTrip())
        }
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "My trips")
        TravelE2eHarness.clickText(device, "LHR → JFK")
        TravelE2eHarness.clickText(device, "View full itinerary")
        TravelE2eHarness.clickText(device, "Change flights")

        TravelE2eHarness.waitText(device, "Pick a flight to change")
        TravelE2eHarness.waitText(device, "LHR → JFK")
        TravelE2eHarness.assertButtonEnabled(device, "Find change options", expectedEnabled = false)

        // Pick a replacement date via DatePickerDialog and request options.
        TravelE2eHarness.pickSingleDate(device, "New date", future = true, confirm = true)
        TravelE2eHarness.clickText(device, "Find change options")

        TravelE2eHarness.waitText(device, "Change options")
        TravelE2eHarness.waitTextContains(device, "$45")
        TravelE2eHarness.clickText(device, "Price & select")

        TravelE2eHarness.waitText(device, "Select & confirm")
        TravelE2eHarness.clickText(device, "Select & confirm")

        TravelE2eHarness.waitText(device, "Change confirmed")
        TravelE2eHarness.clickText(device, "Done")

        // Returns to My trips with the updated $465 fare persisted in Room.
        TravelE2eHarness.waitText(device, "My trips")
        TravelE2eHarness.waitText(device, "$465")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun confirmedStayTrip_stayConfirmationAndDone_returnsToStaysHome() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertBookedTrip(TravelE2eFixtures.confirmedStayTrip())
        }
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "My trips")
        TravelE2eHarness.clickText(device, "Hotel Lumiere")

        TravelE2eHarness.waitText(device, "Booking confirmed")
        TravelE2eHarness.waitText(device, "You're booked!")
        TravelE2eHarness.waitText(device, "STAY77")
        TravelE2eHarness.waitText(device, "Hotel Lumiere")
        TravelE2eHarness.waitText(device, "$185")
        TravelE2eHarness.clickText(device, "Done")

        TravelE2eHarness.waitText(device, "Search hotels")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun pendingPaymentTrips_unexpiredShowsPay_expiredShowsSessionExpired() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertBookedTrip(
                TravelE2eFixtures.pendingFlightTrip(orderId = "ord_pend_live", route = "SFO → NRT", expired = false),
            )
            repo.upsertBookedTrip(
                TravelE2eFixtures.pendingFlightTrip(orderId = "ord_pend_old", route = "LAX → HND", expired = true),
            )
        }
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "My trips")
        TravelE2eHarness.clickText(device, "SFO → NRT")
        TravelE2eHarness.waitText(device, "Payment pending")
        TravelE2eHarness.scrollToText(device, "Complete payment")
        TravelE2eHarness.assertButtonEnabled(device, "Complete payment", expectedEnabled = true)
        assertNull("pending trip should not expose Add to Wallet", device.findObject(By.text("Add to Wallet")))

        // Return to My trips and open the expired pending trip.
        TravelE2eHarness.clickText(device, "View my trips")
        TravelE2eHarness.waitText(device, "My trips")
        TravelE2eHarness.clickText(device, "LAX → HND")
        TravelE2eHarness.waitText(device, "Payment pending")
        TravelE2eHarness.scrollToText(device, "Booking session expired.")
        assertNull("expired trip should not show Complete payment", device.findObject(By.text("Complete payment")))
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun recentSearches_rerunAndClear_updatesHomeAndPersistence() {
        TravelE2eHarness.resetAndSeed { repo ->
            repo.insertRecent(TravelE2eFixtures.sampleFlightRecent())
            repo.insertRecent(TravelE2eFixtures.sampleStayRecent())
        }
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.scrollToText(device, "Recent searches")
        TravelE2eHarness.waitText(device, "SFO → JFK · Jun 15")
        TravelE2eHarness.waitText(device, "Paris · Jul 10–Jul 14")

        // Tap flight recent to re-run search.
        TravelE2eHarness.clickText(device, "SFO → JFK · Jun 15")
        TravelE2eHarness.waitText(device, "SFO → JFK")
        TravelE2eHarness.waitText(device, "Alaska Airlines")
        TravelE2eHarness.navigateBack(device)

        // Clear removes the Recent searches section cleanly.
        TravelE2eHarness.scrollToText(device, "Clear")
        TravelE2eHarness.clickText(device, "Clear")
        TravelE2eHarness.waitGone(device, "Recent searches")
        assertNull(device.findObject(By.text("SFO → JFK · Jun 15")))
        assertNull(device.findObject(By.text("Paris · Jul 10–Jul 14")))
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
