package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect E2E for `:taxi`:
 * - Destination search displays deterministic offline suggestions and selecting
 *   a suggestion updates the field and triggers the fare comparison state.
 * - Signed-out Accounts screen gates payment management behind Lyft sign-in.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun destinationType_displaysStubbedSuggestionsAndSelectsPlace() {
        e2e.stubLocation(
            current = TaxiE2eFixtures.GPS_LOCATION,
            describe = TaxiE2eFixtures.PICKUP_GPS,
            search = { query ->
                if (query.contains("Central", ignoreCase = true)) {
                    listOf(TaxiE2eFixtures.DROPOFF_WORK)
                } else {
                    emptyList()
                }
            },
        )
        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.PICKUP_GPS.name)

        val fields = e2e.editTexts(expectedMinCount = 2)
        fields[1].setText("Central Park")
        e2e.waitText(TaxiE2eFixtures.DROPOFF_WORK.name)
        e2e.clickText(TaxiE2eFixtures.DROPOFF_WORK.name)

        // Signed out with both pickup and dropoff selected -> fare prompt renders.
        e2e.waitText(TaxiE2eFixtures.SIGN_IN_LYFT_FARES)
        e2e.assertAppInForeground()
    }

    @Test
    fun accounts_signedOut_showsPaymentSignInGate() {
        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText(TaxiE2eFixtures.PAYMENT_SIGN_IN)
        assertNull(
            "Add card offered while signed out; sign-in gate missing",
            e2e.device.findObject(By.text(TaxiE2eFixtures.ADD_CARD)),
        )
        e2e.assertAppInForeground()
    }
}
