package com.vayunmathur.taxi.data.lyft

import com.vayunmathur.taxi.data.ActiveRide
import com.vayunmathur.taxi.data.LatLng
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.Provider
import com.vayunmathur.taxi.data.RideQuote
import com.vayunmathur.taxi.data.RideStatus
import com.vayunmathur.taxi.data.RideStatusResult
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: launch reconciliation collapsed a transient [RideStatusResult.Failed]
 * active-ride read into "no ride" (`as? Active`), so an expired pending offer was
 * discarded even when the server had already created the ride — removing the guard
 * against booking (and charging) a second time. Only a known-absent read may discard.
 */
class PendingReconcileTransientTest {

    private fun pending(expiry: Long?) = PendingRideOffer.from(
        quote = RideQuote(
            provider = Provider.LYFT, productId = "lyft", displayName = "Lyft",
            fareLowMinor = 1200, fareHighMinor = 1500, currency = "USD",
            pickupEtaMinutes = 4, tripDurationMinutes = 18, surgeMultiplier = null, capacity = 4,
            offerId = "offer-1", offerToken = "otok", costToken = "ctok", rideType = "lyft",
            costTokenExpiryMs = expiry,
        ),
        pickup = Place("Home", "1 Main St", LatLng(37.1, -122.1)),
        dropoff = Place("Office", "2 Oak Ave", LatLng(37.2, -122.2)),
        chargeAccountId = "acct-1",
        purchaseSessionId = "sess-1",
        savedAtMs = 1000L,
    )

    private fun activeRide() = ActiveRide(
        rideId = "r1",
        status = RideStatus.APPROACHING,
        statusRaw = RideStatus.APPROACHING.wire,
        driver = null,
        vehicle = null,
        driverLocation = null,
        stops = emptyList(),
        raw = "",
    )

    @Test
    fun transientFailureKeepsExpiredPendingOffer() {
        // Exact failing state: offer cost token already expired at relaunch, and the
        // active-ride read fails transiently (HTTP 500). The ride may exist server-side,
        // so the pending offer must survive for the next launch to reconcile again.
        val action = pendingRideAction(
            RideStatusResult.Failed("Lyft returned HTTP 500: kaput"),
            pending(expiry = NOW_MS),
            NOW_MS,
        )
        assertEquals(PendingRideAction.KeepPending, action)
    }

    @Test
    fun transientFailureKeepsValidPendingOffer() {
        val action = pendingRideAction(
            RideStatusResult.Failed("timeout"),
            pending(expiry = FAR_FUTURE_MS),
            NOW_MS,
        )
        assertEquals(PendingRideAction.KeepPending, action)
    }

    @Test
    fun knownAbsentStillDiscardsExpiredOffer() {
        assertEquals(
            PendingRideAction.Discard,
            pendingRideAction(RideStatusResult.None, pending(expiry = NOW_MS), NOW_MS),
        )
        assertEquals(
            PendingRideAction.Discard,
            pendingRideAction(RideStatusResult.Unsupported, pending(expiry = NOW_MS), NOW_MS),
        )
    }

    @Test
    fun knownAbsentKeepsValidOfferAndActiveRestoresTracking() {
        assertEquals(
            PendingRideAction.KeepPending,
            pendingRideAction(RideStatusResult.None, pending(expiry = FAR_FUTURE_MS), NOW_MS),
        )
        assertEquals(
            PendingRideAction.RestoreTracking,
            pendingRideAction(RideStatusResult.Active(activeRide()), pending(expiry = NOW_MS), NOW_MS),
        )
    }

    private companion object {
        private const val NOW_MS = 5_000_000L
        private const val FAR_FUTURE_MS = 9_999_999_999_999L
    }
}
