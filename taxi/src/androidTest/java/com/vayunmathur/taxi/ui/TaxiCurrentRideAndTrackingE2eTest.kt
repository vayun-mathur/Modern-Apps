package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/**
 * E2E coverage for CurrentRideScreen (empty, error + retry, active ride),
 * RideTrackingScreen (deep-link re-entry, all lifecycle statuses, driver &
 * vehicle cards, rideById fallback), CancelRideDialog & CancelResultDialog
 * (both Keep ride / Cancel and Confirm done/failed), and PendingRideOffer
 * launch reconciliation.
 */
@RunWith(AndroidJUnit4::class)
class TaxiCurrentRideAndTrackingE2eTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun currentRide_signedInNoActiveRide_showsEmptyState() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v1/activeride") {
            e2e.http.raw(404, "none", contentType = "text/plain", url = it.url)
        }

        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.CURRENT_RIDE_TAB)
        e2e.waitText(TaxiE2eFixtures.NO_CURRENT_RIDE)
        assertNull(e2e.device.findObject(By.text(TaxiE2eFixtures.CANCEL_RIDE)))
        e2e.assertAppInForeground()
    }

    @Test
    fun currentRide_activeRideError_showsErrorAndRetryLoadsLiveTracking() {
        e2e.seedLyftSignedIn()
        val failFirst = AtomicBoolean(true)
        e2e.http.onRaw("/v1/activeride") { call ->
            if (failFirst.getAndSet(false)) {
                e2e.http.raw(500, "Gateway down", contentType = "text/plain", url = call.url)
            } else {
                e2e.http.raw(
                    200,
                    TaxiE2eFixtures.activeRideJson("ride-retry-1", "approaching", etaSeconds = 300),
                    url = call.url,
                )
            }
        }
        e2e.http.onRaw("/driver-location") {
            e2e.http.raw(200, TaxiE2eFixtures.DRIVER_LOCATION_JSON, url = it.url)
        }

        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.CURRENT_RIDE_TAB)
        e2e.waitText("Couldn't load ride: Lyft returned HTTP 500: Gateway down")
        e2e.clickText(TaxiE2eFixtures.RETRY)

        e2e.waitText(TaxiE2eFixtures.STATUS_EN_ROUTE)
        e2e.waitText("5 min away")
        e2e.waitText("Jo Smith")
        e2e.waitText("Black Toyota Camry")
        e2e.waitText("XYZ123")
        e2e.waitText("4.9")
        e2e.waitText(TaxiE2eFixtures.CALL)
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE)
        e2e.assertAppInForeground()
    }

    @Test
    fun rideTracking_deepLink_rendersActiveLifecycleStatuses() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/driver-location") {
            e2e.http.raw(200, TaxiE2eFixtures.DRIVER_LOCATION_JSON, url = it.url)
        }

        val cases =
            listOf(
                "pending" to TaxiE2eFixtures.STATUS_FINDING,
                "accepted" to TaxiE2eFixtures.STATUS_EN_ROUTE,
                "arrived" to TaxiE2eFixtures.STATUS_ARRIVED,
                "pickedUp" to TaxiE2eFixtures.STATUS_ON_TRIP,
            )
        for ((wireStatus, expectedLabel) in cases) {
            e2e.http.onRaw("/v1/activeride") {
                e2e.http.raw(200, TaxiE2eFixtures.activeRideJson("ride-$wireStatus", wireStatus), url = it.url)
            }
            e2e.launchTrackRideDeepLink("ride-$wireStatus")
            e2e.waitText(expectedLabel)
            e2e.waitText("Jo Smith")
            e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE)
        }
        e2e.assertAppInForeground()
    }

    @Test
    fun rideTracking_terminalStatuses_hideCancelButton() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/driver-location") {
            e2e.http.raw(200, TaxiE2eFixtures.DRIVER_LOCATION_JSON, url = it.url)
        }

        val terminalCases =
            listOf(
                "droppedOff" to TaxiE2eFixtures.RIDE_COMPLETE,
                "canceled" to TaxiE2eFixtures.RIDE_ENDED,
            )
        for ((wireStatus, expectedLabel) in terminalCases) {
            e2e.http.onRaw("/v1/activeride") {
                e2e.http.raw(200, TaxiE2eFixtures.activeRideJson("ride-$wireStatus", wireStatus), url = it.url)
            }
            e2e.launchTrackRideDeepLink("ride-$wireStatus")
            e2e.waitText(expectedLabel)
            e2e.waitText("Jo Smith")
            assertNull(
                "Cancel ride must not appear on terminal status $wireStatus",
                e2e.device.findObject(By.text(TaxiE2eFixtures.CANCEL_RIDE)),
            )
        }
        e2e.assertAppInForeground()
    }

    @Test
    fun rideTracking_activeRide404_fallsBackToRideById() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v1/activeride") {
            e2e.http.raw(404, "none", contentType = "text/plain", url = it.url)
        }
        e2e.http.onRaw("/v1/rides/ride-fallback-7", "GET") {
            e2e.http.raw(200, TaxiE2eFixtures.activeRideJson("ride-fallback-7", "arrived"), url = it.url)
        }
        e2e.http.onRaw("/driver-location") {
            e2e.http.raw(200, TaxiE2eFixtures.DRIVER_LOCATION_JSON, url = it.url)
        }

        e2e.launchTrackRideDeepLink("ride-fallback-7")
        e2e.waitText(TaxiE2eFixtures.STATUS_ARRIVED)
        e2e.waitText("Jo Smith")
        assertTrue(e2e.http.callsTo("/v1/rides/ride-fallback-7", "GET").isNotEmpty())
        e2e.assertAppInForeground()
    }

    @Test
    fun cancelRideDialog_keepRideDismisses_andConfirmCancelEndsTracking() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v1/activeride") {
            e2e.http.raw(200, TaxiE2eFixtures.activeRideJson("ride-cancel-1", "approaching"), url = it.url)
        }
        e2e.http.onRaw("/driver-location") {
            e2e.http.raw(200, TaxiE2eFixtures.DRIVER_LOCATION_JSON, url = it.url)
        }
        e2e.http.onRaw("/cancel", "POST") {
            e2e.http.raw(200, "Cancelled", contentType = "text/plain", url = it.url)
        }

        e2e.launchTrackRideDeepLink("ride-cancel-1")
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE)

        // Cancel / Dismiss path: Keep ride closes dialog and keeps ride active.
        e2e.clickText(TaxiE2eFixtures.CANCEL_RIDE)
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE_TITLE)
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE_MESSAGE)
        e2e.clickInDialog(TaxiE2eFixtures.CANCEL_RIDE_TITLE, TaxiE2eFixtures.KEEP_RIDE)
        e2e.waitGone(TaxiE2eFixtures.CANCEL_RIDE_TITLE)
        assertTrue(e2e.http.callsTo("/cancel").isEmpty())
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE)

        // Confirm path: calls stubbed cancel, shows CancelResultDialog, ends tracking.
        e2e.clickText(TaxiE2eFixtures.CANCEL_RIDE)
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE_TITLE)
        e2e.clickInDialog(TaxiE2eFixtures.CANCEL_RIDE_TITLE, TaxiE2eFixtures.CANCEL_RIDE)
        e2e.waitText(TaxiE2eFixtures.RIDE_CANCELLED)
        assertEquals(1, e2e.http.callsTo("/cancel", "POST").size)

        e2e.clickInDialog(TaxiE2eFixtures.RIDE_CANCELLED, TaxiE2eFixtures.CLOSE)
        e2e.waitGone(TaxiE2eFixtures.RIDE_CANCELLED)
        e2e.waitText(TaxiE2eFixtures.RIDE_ENDED)
        assertNull(e2e.device.findObject(By.text(TaxiE2eFixtures.CANCEL_RIDE)))
        e2e.assertAppInForeground()
    }

    @Test
    fun cancelRideDialog_confirmFailure_showsErrorResultAndKeepsCancelButton() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v1/activeride") {
            e2e.http.raw(200, TaxiE2eFixtures.activeRideJson("ride-cancel-fail", "approaching"), url = it.url)
        }
        e2e.http.onRaw("/driver-location") {
            e2e.http.raw(200, TaxiE2eFixtures.DRIVER_LOCATION_JSON, url = it.url)
        }
        e2e.http.onRaw("/cancel", "POST") {
            e2e.http.raw(500, "Too late to cancel", contentType = "text/plain", url = it.url)
        }

        e2e.launchTrackRideDeepLink("ride-cancel-fail")
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE)

        e2e.clickText(TaxiE2eFixtures.CANCEL_RIDE)
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE_TITLE)
        e2e.clickInDialog(TaxiE2eFixtures.CANCEL_RIDE_TITLE, TaxiE2eFixtures.CANCEL_RIDE)

        val failureMessage = "Couldn't cancel ride: Lyft returned HTTP 500: Too late to cancel"
        e2e.waitText(failureMessage)
        e2e.clickText(TaxiE2eFixtures.CLOSE)
        e2e.waitGone(failureMessage)
        e2e.waitText(TaxiE2eFixtures.CANCEL_RIDE)
        e2e.assertAppInForeground()
    }

    @Test
    fun pendingRideReconciliation_restoresActiveRideAndClearsPending() {
        e2e.seedLyftSignedIn()
        e2e.seedPendingRide(TaxiE2eFixtures.pendingRideOffer(TaxiE2eFixtures.FIXED_FUTURE_TOKEN_MS))
        e2e.http.onRaw("/v1/activeride") {
            e2e.http.raw(200, TaxiE2eFixtures.activeRideJson("ride-reconciled-1", "accepted"), url = it.url)
        }

        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.PICKUP_HOME.name)
        e2e.waitText(TaxiE2eFixtures.DROPOFF_WORK.name)
        e2e.waitUntil(message = "expected pending ride to be cleared after reconciliation") {
            e2e.pendingRide() == null
        }
        assertTrue(e2e.http.callsTo("/v1/core_trips/create").isEmpty())
        e2e.assertAppInForeground()
    }

    @Test
    fun pendingRideReconciliation_expiredOfferDiscarded_andValidOfferKeptWithoutRebook() {
        e2e.seedLyftSignedIn()
        e2e.seedPendingRide(TaxiE2eFixtures.pendingRideOffer(TaxiE2eFixtures.FIXED_EXPIRED_TOKEN_MS))
        e2e.http.onRaw("/v1/activeride") {
            e2e.http.raw(404, "none", contentType = "text/plain", url = it.url)
        }

        e2e.launchRideHome()
        e2e.waitUntil(message = "expected expired pending ride to be discarded") {
            e2e.pendingRide() == null
        }
        assertTrue(e2e.http.callsTo("/v1/core_trips/create").isEmpty())

        // Still-valid offer with 404 active ride restores trip inputs and stays pending.
        e2e.seedPendingRide(TaxiE2eFixtures.pendingRideOffer(TaxiE2eFixtures.FIXED_FUTURE_TOKEN_MS))
        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.PICKUP_HOME.name)
        e2e.waitText(TaxiE2eFixtures.DROPOFF_WORK.name)
        assertNotNull("valid pending offer should stay persisted", e2e.pendingRide())
        assertTrue(e2e.http.callsTo("/v1/core_trips/create").isEmpty())
        e2e.assertAppInForeground()
    }
}
