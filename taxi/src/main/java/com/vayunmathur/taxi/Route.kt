package com.vayunmathur.taxi

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: CurrentRide: polls Lyft for a live active ride; no stateless slice
// SCREENSHOT COVERAGE EXCEPTION: Accounts: reads Lyft token store and live payment methods; no stateless slice
// SCREENSHOT COVERAGE EXCEPTION: LyftSignIn: live phone/SMS sign-in with token persistence; no stateless slice
// SCREENSHOT COVERAGE EXCEPTION: RideTracking: polls live ride status/location and starts tracking service
/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading screen shown while local account and pending-ride state hydrate. */
    @Serializable data object Loading : Route
    /** Immutable value describing ride tracking; carries rideId. */
    @Serializable data object Ride : Route
    /** Current active ride route. */
    @Serializable data object CurrentRide : Route
    /** Ride-provider accounts route. */
    @Serializable data object Accounts : Route
    /** Lyft sign-in route. */
    @Serializable data object LyftSignIn : Route
    /** Live tracking route for the ride identified by [rideId]. */
    @Serializable data class RideTracking(val rideId: String) : Route

    /** Sign-out confirmation dialog destination for the Lyft account. */
    @Serializable data object SignOutDialog : Route

    /** Add-card dialog destination for the Lyft account. */
    @Serializable data object AddCardDialog : Route

    /** Cancel confirmation dialog destination for the ride identified by [rideId]. */
    @Serializable data class CancelRideDialog(val rideId: String) : Route

    /**
     * Cancel-result dialog destination for the ride identified by [rideId].
     * [outcome] is `done`, `failed` or `unsupported`; [message] carries the
     * provider message for the `failed` outcome.
     */
    @Serializable data class CancelResultDialog(
        val rideId: String,
        val outcome: String,
        val message: String,
    ) : Route
}
