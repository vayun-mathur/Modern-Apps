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
 * Search-submission effect E2E (empty states & back navigation):
 *
 * Uses `TravelE2eFixtures.installEmptyTransport()` so offline headless runs
 * assert exact empty-state surfaces without network flakes:
 * - Round-trip submit → `Route.OutboundSelect` ("Choose flights", "Step 1 of 2", "No flights available.")
 * - One-way submit → `Route.FlightResults` ("LON → NYC", "No flights found.")
 * - Stays submit → `Route.StayResults` ("Hotels in Paris, France", "No hotels found.")
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Before
    fun setUp() {
        TravelE2eHarness.clearAllState()
        TravelE2eFixtures.installEmptyTransport()
    }

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun roundTripFlightSearch_emptyResults_showsOutboundSelectEmptyAndReturnsToForm() {
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.pickAirportSuggestion(device, "From", "LON", "LON · London")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "NYC", "NYC · New York")
        TravelE2eHarness.pickDateRange(device, "Depart", confirm = true)
        TravelE2eHarness.clickText(device, "Search flights")

        // Round-trip searches route to OutboundSelect ("Choose flights" / "Step 1 of 2").
        TravelE2eHarness.waitText(device, "Choose flights")
        TravelE2eHarness.waitText(device, "Step 1 of 2")
        TravelE2eHarness.waitText(device, "No flights available.")
        assertNull("search form still showing after submit", device.findObject(By.text("Search flights")))

        // Navigating back restores Flights home with the recorded recent search.
        TravelE2eHarness.navigateBack(device)
        TravelE2eHarness.waitText(device, "Search flights")
        TravelE2eHarness.scrollToText(device, "Recent searches")
        TravelE2eHarness.waitTextContains(device, "LON → NYC")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun oneWayFlightSearch_emptyResults_showsFlightResultsTitleAndEmptyMessage() {
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "Round trip")
        TravelE2eHarness.clickText(device, "One-way")
        TravelE2eHarness.pickAirportSuggestion(device, "From", "LON", "LON · London")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "NYC", "NYC · New York")
        TravelE2eHarness.pickSingleDate(device, "Depart", future = true, confirm = true)
        TravelE2eHarness.clickText(device, "Search flights")

        TravelE2eHarness.waitText(device, "LON → NYC")
        TravelE2eHarness.waitText(device, "No flights found.")
        assertNull("search form still showing after submit", device.findObject(By.text("Search flights")))

        TravelE2eHarness.navigateBack(device)
        TravelE2eHarness.waitText(device, "Search flights")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun staysSearch_emptyResults_showsHotelsInTitleAndEmptyMessage() {
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "Stays")
        TravelE2eHarness.waitText(device, "Search hotels")
        TravelE2eHarness.fillLabeledField(device, "Destination or hotel", "Paris")
        TravelE2eHarness.clickText(device, "Paris, France")
        TravelE2eHarness.pickDateRange(device, "Check-in", confirm = true)
        TravelE2eHarness.clickText(device, "Search hotels")

        TravelE2eHarness.waitText(device, "Hotels in Paris, France")
        TravelE2eHarness.waitText(device, "No hotels found.")
        assertNull("stays form still showing after submit", device.findObject(By.text("Search hotels")))

        TravelE2eHarness.navigateBack(device)
        TravelE2eHarness.waitText(device, "Search hotels")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
