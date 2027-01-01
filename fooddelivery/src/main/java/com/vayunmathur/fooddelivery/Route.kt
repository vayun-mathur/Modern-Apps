package com.vayunmathur.fooddelivery

import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for restaurant discovery, menus, cart, hosted checkout, and live order tracking. */
sealed interface Route : NavKey {
    /** Startup loading route shown until initial local cart, saved address, and order state hydrate. */
    @Serializable data object Loading : Route

    /** Discover & Search tab (restaurant search around saved location). */
    @Serializable data object Home : Route

    /** Cart tab (single-establishment cart). */
    @Serializable data object Cart : Route

    /** Orders tab (local order history + live status polling). */
    @Serializable data object Orders : Route

    /** Location tab (local saved delivery addresses; no server account required). */
    @Serializable data object Account : Route

    /** Menu page for the establishment identified by [id]. */
    @Serializable data class Restaurant(
        val id: String,
    ) : Route

    /** Hosted UCP checkout flow for the current cart. */
    @Serializable data object Checkout : Route

    /** Live status tracking for the order session identified by [sessionId]. */
    @Serializable data class OrderTracking(
        val sessionId: String,
    ) : Route

    /**
     * Dialog destination customizing modifiers and optional kitchen note for [dish].
     * [cartIndex] is the cart line being edited, or -1 when adding a new line from a menu.
     */
    @Serializable data class ModifierPickerDialog(
        val establishmentId: String,
        val establishmentName: String = "",
        val dish: FoodDish,
        val initialSelection: List<SelectedModifier> = emptyList(),
        val initialNote: String = "",
        val cartIndex: Int = -1,
    ) : Route

    /** Dialog destination confirming that [item] replaces a cart from another establishment. */
    @Serializable data class PendingCartDialog(
        val item: CartItem,
    ) : Route
}
