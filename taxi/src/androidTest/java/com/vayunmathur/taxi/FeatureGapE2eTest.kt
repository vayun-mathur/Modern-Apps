package com.vayunmathur.taxi

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Signed-out and no-ride gate E2E checks for `:taxi`:
 * - Accounts -> LyftSignIn phone form navigation
 * - Signed-out payment gate keeps Add card hidden
 * - Signed-out Current ride shows no-ride empty state with no Track/Cancel UI
 *
 * Seeded signed-in, AddCard, CancelRide, LyftBooking, and RideTracking E2E flows
 * are exercised in dedicated suites under `com.vayunmathur.taxi.ui`.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun lyftSignIn_fromAccounts_showsPhoneForm() {
        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText(TaxiE2eFixtures.LYFT_PROVIDER)
        e2e.waitText(TaxiE2eFixtures.NOT_SIGNED_IN)
        e2e.clickText(TaxiE2eFixtures.LYFT_PROVIDER)
        e2e.waitText(TaxiE2eFixtures.PHONE_LABEL)
        e2e.waitText(TaxiE2eFixtures.SEND_CODE)
        e2e.assertAppInForeground()
    }

    @Test
    fun addCard_signedOutGate_keepsAddCardHidden() {
        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText(TaxiE2eFixtures.PAYMENT_SIGN_IN)
        assertNull(
            "Add card appeared while signed out",
            e2e.device.findObject(By.text(TaxiE2eFixtures.ADD_CARD)),
        )
        e2e.assertAppInForeground()
    }

    @Test
    fun cancelRideDialog_noRideState_noCancelAffordance() {
        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.CURRENT_RIDE_TAB)
        e2e.waitText(TaxiE2eFixtures.NO_CURRENT_RIDE)
        assertNull(
            "Cancel ride appeared with no ride in progress",
            e2e.device.findObject(By.text(TaxiE2eFixtures.CANCEL_RIDE)),
        )
        e2e.assertAppInForeground()
    }

    @Test
    fun rideTracking_noRideState_doesNotRenderTrackingScreen() {
        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.CURRENT_RIDE_TAB)
        e2e.waitText(TaxiE2eFixtures.NO_CURRENT_RIDE)
        assertNull(
            "Track ride title appeared with no ride in progress",
            e2e.device.findObject(By.text(TaxiE2eFixtures.TRACK_RIDE)),
        )
        e2e.assertAppInForeground()
    }
}
