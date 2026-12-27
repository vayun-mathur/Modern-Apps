package com.vayunmathur.travel.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Search-form dropdowns and dialog routes E2E: exercises every dropdown on the
 * Flights and Stays forms plus both Cancel and Confirm paths of all three
 * dialog routes (`PassengerPickerDialog`, `DateRangeDialog`, `DatePickerDialog`).
 */
@RunWith(AndroidJUnit4::class)
class TravelDialogsAndFormE2eTest {
    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun flightDropdowns_tripTypeCabinAndMaxStops_updateFormControls() {
        val device = TravelE2eHarness.launchApp()

        // Trip type: Round trip -> One-way hides Return; back to Round trip restores Return.
        TravelE2eHarness.waitDesc(device, "Return")
        TravelE2eHarness.clickText(device, "Round trip")
        TravelE2eHarness.clickText(device, "One-way")
        TravelE2eHarness.waitText(device, "One-way")
        TravelE2eHarness.waitDescGone(device, "Return")

        TravelE2eHarness.clickText(device, "One-way")
        TravelE2eHarness.clickText(device, "Round trip")
        TravelE2eHarness.waitDesc(device, "Return")

        // Cabin dropdown: Economy -> Business.
        TravelE2eHarness.clickText(device, "Economy")
        TravelE2eHarness.clickText(device, "Business")
        TravelE2eHarness.waitText(device, "Business")

        // Max stops dropdown: 2+ stops -> Nonstop.
        TravelE2eHarness.clickText(device, "2+ stops")
        TravelE2eHarness.clickText(device, "Nonstop")
        TravelE2eHarness.waitText(device, "Nonstop")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun passengerPickerDialog_cancelDiscardsChanges_confirmUpdatesMix() {
        val device = TravelE2eHarness.launchApp()

        // Open passenger picker, modify counts, then Cancel -> mix stays at 1 passenger.
        TravelE2eHarness.clickDesc(device, "1 passenger")
        TravelE2eHarness.waitText(device, "Adults")
        TravelE2eHarness.waitText(device, "Children")
        TravelE2eHarness.waitText(device, "Aged 2–11")
        TravelE2eHarness.waitText(device, "In seat")
        TravelE2eHarness.waitText(device, "On lap")
        TravelE2eHarness.clickDesc(device, "Increase Adults")
        TravelE2eHarness.clickDesc(device, "Increase Children")
        TravelE2eHarness.clickText(device, "Cancel")
        TravelE2eHarness.waitGone(device, "Adults")
        TravelE2eHarness.waitDesc(device, "1 passenger")

        // Re-open, set 2 Adults + 1 Child + 1 Infant in seat, then Done -> 4 passengers.
        TravelE2eHarness.clickDesc(device, "1 passenger")
        TravelE2eHarness.waitText(device, "Adults")
        TravelE2eHarness.clickDesc(device, "Increase Adults")
        TravelE2eHarness.clickDesc(device, "Increase Children")
        TravelE2eHarness.clickDesc(device, "Increase Infants in seat")
        TravelE2eHarness.clickText(device, "Done")
        TravelE2eHarness.waitGone(device, "Adults")
        TravelE2eHarness.waitDesc(device, "4 passengers")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun flightDateRangeDialog_cancelKeepsFieldsBlank_confirmPopulatesDates() {
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.pickAirportSuggestion(device, "From", "LON", "LON · London")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "NYC", "NYC · New York")

        // Cancel leaves Depart/Return empty and Search flights disabled.
        TravelE2eHarness.pickDateRange(device, "Depart", confirm = false)
        assertNotNull(device.findObject(By.desc("Depart")))
        assertNull(device.findObject(By.descContains("Depart: ")))
        TravelE2eHarness.assertButtonEnabled(device, "Search flights", expectedEnabled = false)

        // Confirm fills both fields and enables Search flights.
        TravelE2eHarness.pickDateRange(device, "Depart", confirm = true)
        TravelE2eHarness.waitDescContains(device, "Depart: ")
        TravelE2eHarness.waitDescContains(device, "Return: ")
        TravelE2eHarness.assertButtonEnabled(device, "Search flights", expectedEnabled = true)
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun oneWayDatePickerDialog_cancelKeepsBlank_confirmPopulatesDepart() {
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "Round trip")
        TravelE2eHarness.clickText(device, "One-way")
        TravelE2eHarness.pickAirportSuggestion(device, "From", "SFO", "SFO · San Francisco")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "JFK", "JFK · New York")

        // Cancel keeps Depart empty and submit disabled.
        TravelE2eHarness.pickSingleDate(device, "Depart", future = true, confirm = false)
        assertNotNull(device.findObject(By.desc("Depart")))
        TravelE2eHarness.assertButtonEnabled(device, "Search flights", expectedEnabled = false)

        // Confirm fills Depart and enables Search flights.
        TravelE2eHarness.pickSingleDate(device, "Depart", future = true, confirm = true)
        TravelE2eHarness.waitDescContains(device, "Depart: ")
        TravelE2eHarness.assertButtonEnabled(device, "Search flights", expectedEnabled = true)
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun staysForm_roomsGuestsAndDateRangeCancelConfirm() {
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.clickText(device, "Stays")
        TravelE2eHarness.waitText(device, "Search hotels")

        // Rooms dropdown: 1 room -> 2 rooms.
        TravelE2eHarness.clickText(device, "1 room")
        TravelE2eHarness.clickText(device, "2")
        TravelE2eHarness.waitText(device, "2 rooms")

        // Guests dropdown: 2 guests -> 3 guests.
        TravelE2eHarness.clickText(device, "2 guests")
        TravelE2eHarness.clickText(device, "3")
        TravelE2eHarness.waitText(device, "3 guests")

        // Offline destination suggestion.
        TravelE2eHarness.fillLabeledField(device, "Destination or hotel", "Paris")
        TravelE2eHarness.clickText(device, "Paris, France")

        // Check-in/Check-out DateRangeDialog Cancel then Confirm.
        TravelE2eHarness.pickDateRange(device, "Check-in", confirm = false)
        assertNotNull(device.findObject(By.desc("Check-in")))
        TravelE2eHarness.assertButtonEnabled(device, "Search hotels", expectedEnabled = false)

        TravelE2eHarness.pickDateRange(device, "Check-in", confirm = true)
        TravelE2eHarness.waitDescContains(device, "Check-in: ")
        TravelE2eHarness.waitDescContains(device, "Check-out: ")
        TravelE2eHarness.assertButtonEnabled(device, "Search hotels", expectedEnabled = true)
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
