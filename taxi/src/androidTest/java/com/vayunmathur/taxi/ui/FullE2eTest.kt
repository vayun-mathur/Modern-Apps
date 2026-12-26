package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E startup smoke test: launches the app, grants requested permissions,
 * and asserts `Route.Loading` resolves onto `Route.Ride` with its inputs and
 * bottom navigation tabs rendered offline with zero network calls.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun launch_grantsPermissions_resolvesLoadingToRideTab() {
        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.RIDE_TAB)
        e2e.waitText(TaxiE2eFixtures.PICKUP_LABEL)
        e2e.waitText(TaxiE2eFixtures.DESTINATION_LABEL)
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)
        assertTrue("startup while signed out should make zero HTTP calls", e2e.http.calls.isEmpty())
        e2e.assertAppInForeground()
    }
}
