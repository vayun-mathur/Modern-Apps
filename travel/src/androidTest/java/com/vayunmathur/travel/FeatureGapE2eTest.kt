package com.vayunmathur.travel

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.travel.ui.TravelE2eFixtures
import com.vayunmathur.travel.ui.TravelE2eHarness
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-coverage E2E for `:travel`: verifies fresh empty home vs seeded
 * Trips entry, Settings entry, OfferReview → Passengers, and StayDetail →
 * StayGuests using deterministic Room fixtures and the offline
 * `travelTransport` seam.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun tripsEntry_absentWhenEmpty_presentAndNavigableWhenSeeded() {
        val device = TravelE2eHarness.launchApp()
        assertNull("My trips appeared with no booked trips", device.findObject(By.text("My trips")))

        // Seed a confirmed trip and relaunch: My trips action + hub now open cleanly.
        TravelE2eHarness.resetAndSeed { repo ->
            repo.upsertBookedTrip(TravelE2eFixtures.confirmedFlightTrip())
        }
        TravelE2eFixtures.installFullTransport()
        val relaunched = TravelE2eHarness.launchApp()
        TravelE2eHarness.waitText(relaunched, "My trips")
        TravelE2eHarness.clickText(relaunched, "My trips")
        TravelE2eHarness.waitText(relaunched, "LHR → JFK")
        TravelE2eHarness.waitTextContains(relaunched, "REF884")
        assertEquals(TravelE2eHarness.packageName(), relaunched.currentPackageName)
    }

    @Test
    fun offerReviewAndPassengers_opensFromDeterministicSearchResult() {
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "Round trip")
        TravelE2eHarness.clickText(device, "One-way")
        TravelE2eHarness.pickAirportSuggestion(device, "From", "SFO", "SFO · San Francisco")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "JFK", "JFK · New York")
        TravelE2eHarness.pickSingleDate(device, "Depart", future = true, confirm = true)
        TravelE2eHarness.clickText(device, "Search flights")

        TravelE2eHarness.waitText(device, "SFO → JFK")
        TravelE2eHarness.clickText(device, "Alaska Airlines")

        TravelE2eHarness.waitText(device, "Review flight")
        TravelE2eHarness.waitText(device, "Fare policies")
        TravelE2eHarness.clickText(device, "Continue")

        TravelE2eHarness.waitText(device, "Passengers")
        TravelE2eHarness.waitText(device, "Given name")
        TravelE2eHarness.waitText(device, "Family name")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun settings_fromHomeIcon_showsFrequentFlyerAndProfiles() {
        val device = TravelE2eHarness.launchApp()
        TravelE2eHarness.openSettings(device)
        TravelE2eHarness.waitText(device, "Frequent flyer numbers")
        TravelE2eHarness.waitText(device, "Booking profiles")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun staysDetailAndGuests_opensFromDeterministicStayResult() {
        TravelE2eFixtures.installFullTransport()
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "Stays")
        TravelE2eHarness.waitText(device, "Search hotels")
        TravelE2eHarness.fillLabeledField(device, "Destination or hotel", "Paris")
        TravelE2eHarness.clickText(device, "Paris, France")
        TravelE2eHarness.pickDateRange(device, "Check-in", confirm = true)
        TravelE2eHarness.clickText(device, "Search hotels")

        TravelE2eHarness.waitText(device, "Hotels in Paris, France")
        TravelE2eHarness.clickText(device, "Hotel Lumiere Paris")

        TravelE2eHarness.waitText(device, "Rooms")
        TravelE2eHarness.waitText(device, "Deluxe King")
        TravelE2eHarness.clickText(device, "Breakfast")

        TravelE2eHarness.waitText(device, "Guest details")
        TravelE2eHarness.waitText(device, "$185")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
