package com.vayunmathur.fooddelivery

import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for browsing, checkout, order tracking, and email verification. */
sealed interface Route : NavKey {
    /** Startup loading route shown until initial local auth, saved address, and cart state hydrate. */
    @Serializable data object Loading : Route
    /** The Home tab (restaurant browse). Sibling of the other tab routes. */
    @Serializable data object Home : Route
    /** The Cart tab. Sibling of the other tab routes. */
    @Serializable data object Cart : Route
    /** The Deals tab. Sibling of the other tab routes. */
    @Serializable data object Deals : Route
    /** The Orders tab. Sibling of the other tab routes. */
    @Serializable data object Orders : Route
    /** The Account tab. Sibling of the other tab routes. */
    @Serializable data object Account : Route
    /** The menu page for the restaurant identified by [id]. */
    @Serializable data class Restaurant(val id: Int) : Route
    /** The checkout flow for the current cart. */
    @Serializable data object Checkout : Route
    /** Live tracking for the order identified by [orderId]. */
    @Serializable data class OrderTracking(val orderId: Int) : Route
    /** Email-verification screen for [customerId] carrying its verification [token]. */
    @Serializable data class EmailVerification(val customerId: String, val token: String) : Route

    /** Dialog destination editing the profile of [customer]; the host posts the save. */
    @Serializable data class EditProfileDialog(val customer: Customer) : Route

    /** Dialog destination confirming account deletion; the host performs the delete. */
    @Serializable data object DeleteAccountDialog : Route

    /**
     * Dialog destination picking modifiers for [item]. [cartIndex] is the cart
     * line being re-customised, or -1 when the pick adds a new line from the
     * restaurant page; [initialSelection] reopens an existing pick.
     */
    @Serializable data class ModifierPickerDialog(
        val item: MenuItem,
        val merchantName: String = "",
        val initialSelection: List<SelectedModifier> = emptyList(),
        val cartIndex: Int = -1,
    ) : Route

    /** Dialog destination confirming that [item] replaces a cart from another restaurant. */
    @Serializable data class PendingCartDialog(val item: CartItem) : Route

    /** Dialog destination rating the finished order [orderId] (server key [orderUuid]). */
    @Serializable data class OrderFeedbackDialog(val orderId: Int, val orderUuid: String?) : Route
}
