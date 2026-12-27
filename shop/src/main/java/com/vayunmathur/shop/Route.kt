package com.vayunmathur.shop

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: EmbeddedCheckout: secret continue_url is memory-only; Layoutlib cannot load WebView

/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading route shown until initial local profile, cart, and order stores hydrate. */
    @Serializable
    data object Loading : Route

    /**
     * First-run profile gate. The graph root while the saved profile is
     * incomplete; replaced by [Search] via reset once it validates, so Back
     * can never return to the gate. Later profile edits stay in the Profile
     * tab inside [Search] and never use this route.
     */
    @Serializable
    data object ProfileSetup : Route

    /** Singleton holding search state and operations. */
    @Serializable
    data object Search : Route

    /** Immutable value describing product detail. */
    @Serializable
    data class ProductDetail(
        val variantId: String,
        val platformId: String,
        val shopDomain: String,
    ) : Route

    /** Singleton holding cart state and operations. */
    @Serializable
    data object Cart : Route

    /** Singleton holding orders state and operations. */
    @Serializable
    data object Orders : Route

    /** Dialog route for adding a new manual shipment or editing an existing one by [checkoutId]. */
    @Serializable
    data class TrackShipmentDialog(
        val checkoutId: String? = null,
    ) : Route

    /** Singleton holding profile state and operations. */
    @Serializable
    data object Profile : Route

    /**
     * Merchant checkout for one store. The request (with its secret-bearing
     * URL) lives in ShopViewModel, never in saved state; the route carries
     * only the store identity so a restored entry can validate that the
     * in-memory request is the checkout it names.
     */
    @Serializable
    data class EmbeddedCheckout(
        val platformId: String,
        val shopDomain: String,
    ) : Route
}
