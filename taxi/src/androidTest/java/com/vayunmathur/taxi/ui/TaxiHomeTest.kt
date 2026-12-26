package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: launch onto the Ride tab, switch to the Current ride tab, and verify
 * its signed-out empty state renders cleanly offline.
 */
@RunWith(AndroidJUnit4::class)
class TaxiHomeTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun currentRideTab_opensFromRide_showsEmptyState() {
        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.CURRENT_RIDE_TAB)
        e2e.waitText(TaxiE2eFixtures.NO_CURRENT_RIDE)
        e2e.assertAppInForeground()
    }
}
