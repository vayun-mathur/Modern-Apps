package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: launch onto the Ride tab and assert both route input fields, the
 * current-location action, and the empty-route prompt render cleanly.
 */
@RunWith(AndroidJUnit4::class)
class TaxiRideTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun rideTab_showsPickupDestinationAndEmptyPrompt() {
        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.PICKUP_LABEL)
        e2e.waitText(TaxiE2eFixtures.DESTINATION_LABEL)
        e2e.waitDesc(TaxiE2eFixtures.USE_CURRENT_LOCATION_DESC)
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)
        e2e.assertAppInForeground()
    }
}
