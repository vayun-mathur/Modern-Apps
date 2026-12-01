package com.vayunmathur.maps

import com.vayunmathur.library.util.NavKey
import com.vayunmathur.maps.domain.RouteService
import kotlinx.serialization.Serializable

/** Contract for route. */
@Serializable
sealed interface Route: NavKey {
    /** Singleton holding map page state and operations. */
    @Serializable
    data object MapPage: Route
    /** Singleton holding settings page state and operations. */
    @Serializable
    data object SettingsPage: Route
    /** Singleton holding saved places page state and operations. */
    @Serializable
    data object SavedPlacesPage: Route
    /** Full-screen Street View viewer for the nearest pano to a point. */
    // SCREENSHOT COVERAGE EXCEPTION: StreetView: renders a live Google panorama fetched over the network inside a GL sphere; without network/GL only its black loading box exists, so no deterministic Layoutlib capture is possible.
    @Serializable
    data class StreetView(val lat: Double, val lon: Double): Route
    /** Turn-by-turn UI over the map, driven by the guidance engine. */
    @Serializable
    data class Navigating(val destLabel: String, val mode: RouteService.TravelMode): Route

    /**
     * First-launch Google services consent dialog (`DialogPage()`). No
     * arguments: the host records the choice through the settings
     * ViewModel, which also marks consent as asked, so it never re-pushes.
     */
    @Serializable
    data object GoogleConsentDialog : Route

    /**
     * Chooser for a contact pick that resolved to several postal addresses
     * (`DialogPage()`). The candidate addresses travel in the route; the
     * picked address returns through the result registry under
     * [resultKey], which the pushing site chose (search sheet vs search
     * bar deliver a picked address differently).
     */
    @Serializable
    data class ContactAddressChooserDialog(
        val addresses: List<String>,
        val resultKey: String,
    ) : Route

    /**
     * End-trip confirmation dialog (`DialogPage()`), pushed over
     * [Navigating]. No arguments: confirming stops the guidance session
     * and pops the [Navigating] entry underneath.
     */
    @Serializable
    data object EndTripDialog : Route

    /**
     * Rename dialog for one saved place (`DialogPage()`). The place
     * identity (name + coordinates, its stored key) travels in the route;
     * the host renames through the saved-places ViewModel.
     */
    @Serializable
    data class RenameSavedPlaceDialog(
        val name: String,
        val lat: Double,
        val lon: Double,
    ) : Route

    /** Create-list dialog for saved places (`DialogPage()`). No arguments. */
    @Serializable
    data object CreateSavedListDialog : Route

    /**
     * Add-to-list dialog for one saved place (`DialogPage()`). The place
     * identity travels in the route; the offered lists are read from the
     * saved-places ViewModel by the host.
     */
    @Serializable
    data class AddSavedPlaceToListDialog(
        val name: String,
        val lat: Double,
        val lon: Double,
    ) : Route
}
