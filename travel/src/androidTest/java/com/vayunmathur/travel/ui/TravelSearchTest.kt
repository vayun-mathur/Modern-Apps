package com.vayunmathur.travel.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Offline airport autocomplete + swap E2E: exercises `AirportCatalog` lookups
 * in `PlaceAutocompleteField` for both From and To, then swaps them via the
 * swap button and verifies the fields exchange places cleanly.
 */
@RunWith(AndroidJUnit4::class)
class TravelSearchTest {

    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun airportAutocomplete_selectAndSwap_updatesOriginAndDestination() {
        val device = TravelE2eHarness.launchApp()

        TravelE2eHarness.pickAirportSuggestion(device, "From", "LON", "LON · London")
        TravelE2eHarness.pickAirportSuggestion(device, "To", "NYC", "NYC · New York")

        val lonBefore = TravelE2eHarness.waitTextContains(device, "LON · London").visibleBounds.centerX()
        val nycBefore = TravelE2eHarness.waitTextContains(device, "NYC · New York").visibleBounds.centerX()
        assertTrue("expected LON on the left before swap", lonBefore < nycBefore)

        // Swap origin and destination.
        TravelE2eHarness.clickDesc(device, "Swap origin and destination")

        val nycAfter = TravelE2eHarness.waitTextContains(device, "NYC · New York").visibleBounds.centerX()
        val lonAfter = TravelE2eHarness.waitTextContains(device, "LON · London").visibleBounds.centerX()
        assertTrue("expected NYC on the left after swap", nycAfter < lonAfter)

        // Without dates, Search flights remains disabled and form stays stable.
        TravelE2eHarness.assertButtonEnabled(device, "Search flights", expectedEnabled = false)
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
        assertTrue(device.findObject(By.text("Search flights")) != null)
    }
}
