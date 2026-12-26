package com.vayunmathur.travel.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Home bottom-bar navigation E2E: switches between Flights and Stays tabs and
 * verifies each search form renders and preserves hoisted state across tab
 * switches.
 */
@RunWith(AndroidJUnit4::class)
class TravelHomeTest {

    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun bottomNav_switchBetweenFlightsAndStays_preservesHoistedFormState() {
        val device = TravelE2eHarness.launchApp()

        // Fill origin on Flights before switching to Stays.
        TravelE2eHarness.pickAirportSuggestion(device, "From", "LON", "LON · London")

        // Switch bottom bar to Stays.
        TravelE2eHarness.clickText(device, "Stays")
        TravelE2eHarness.waitText(device, "Search hotels")
        TravelE2eHarness.waitText(device, "Destination or hotel")
        TravelE2eHarness.waitText(device, "Check-in")
        TravelE2eHarness.waitText(device, "Check-out")
        TravelE2eHarness.waitText(device, "1 room")
        TravelE2eHarness.waitText(device, "2 guests")
        TravelE2eHarness.assertButtonEnabled(device, "Search hotels", expectedEnabled = false)

        // Switch back to Flights and verify the hoisted origin text survived.
        TravelE2eHarness.clickText(device, "Flights")
        TravelE2eHarness.waitText(device, "Search flights")
        TravelE2eHarness.waitTextContains(device, "LON · London")
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
