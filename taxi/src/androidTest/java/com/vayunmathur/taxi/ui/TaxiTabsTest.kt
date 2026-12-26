package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: walk all bottom-bar tabs (Ride -> Current ride -> Settings -> Ride)
 * and assert each destination paints its expected content offline.
 */
@RunWith(AndroidJUnit4::class)
class TaxiTabsTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun tabs_navigateAcrossAllBottomBarDestinationsAndBack() {
        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.DESTINATION_LABEL)
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)

        e2e.clickText(TaxiE2eFixtures.CURRENT_RIDE_TAB)
        e2e.waitText(TaxiE2eFixtures.NO_CURRENT_RIDE)

        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText(TaxiE2eFixtures.PAYMENT_METHODS)
        e2e.waitText(TaxiE2eFixtures.LYFT_PROVIDER)
        e2e.waitText(TaxiE2eFixtures.NOT_SIGNED_IN)

        e2e.clickText(TaxiE2eFixtures.RIDE_TAB)
        e2e.waitText(TaxiE2eFixtures.DESTINATION_LABEL)
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)
        e2e.assertAppInForeground()
    }
}
