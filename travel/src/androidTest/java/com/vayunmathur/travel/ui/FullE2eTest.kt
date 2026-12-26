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
 * Smoke E2E: launches `:travel` from a clean Room state, clears any permission
 * gate, waits past `Route.Loading` onto `Route.FlightsHome`, and verifies all
 * initial Flights home chrome and form controls render cleanly.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun launch_grantsPermissions_showsFlightSearch() {
        val device = TravelE2eHarness.launchApp()

        // Home chrome and FlightSearchForm controls after Route.Loading resolves.
        TravelE2eHarness.waitText(device, "Travel")
        TravelE2eHarness.waitText(device, "Flights")
        TravelE2eHarness.waitText(device, "Stays")
        TravelE2eHarness.waitText(device, "Round trip")
        TravelE2eHarness.waitText(device, "Economy")
        TravelE2eHarness.waitText(device, "2+ stops")
        TravelE2eHarness.waitText(device, "From")
        TravelE2eHarness.waitText(device, "To")
        TravelE2eHarness.waitText(device, "Depart")
        TravelE2eHarness.waitText(device, "Return")
        TravelE2eHarness.assertButtonEnabled(device, "Search flights", expectedEnabled = false)

        // Fresh state has no saved trips or recent searches.
        assertNull(device.findObject(By.text("My trips")))
        assertNull(device.findObject(By.text("Recent searches")))
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
