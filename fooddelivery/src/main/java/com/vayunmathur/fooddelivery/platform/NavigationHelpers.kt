package com.vayunmathur.fooddelivery.platform

import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.library.util.NavBackStack

/**
 * Re-tapping into the same destination class replaces the detail instead of stacking it
 * on two-pane layouts.
 */
internal fun NavBackStack<Route>.pushDetail(route: Route) {
    if (backStack.isNotEmpty() && last()::class == route::class) setLast(route) else add(route)
}

/**
 * Single-establishment cart scope per UCP `dev.ucp.food.checkout`: every checkout session
 * targets one establishment, so items from another establishment require starting a new cart.
 */
internal fun List<CartItem>.canAddFromSameEstablishment(item: CartItem): Boolean {
    val currentId = firstOrNull()?.establishmentId ?: return true
    return currentId.isBlank() || item.establishmentId.isBlank() || currentId == item.establishmentId
}

/** Maps a tab index (0=Discover, 1=Cart, 2=Orders, 3=Location) into its sibling tab [Route]. */
internal fun tabRouteFor(initialTab: Int): Route =
    when (initialTab.coerceIn(FIRST_TAB, LAST_TAB)) {
        FIRST_TAB -> Route.Home
        CART_TAB -> Route.Cart
        ORDERS_TAB -> Route.Orders
        else -> Route.Account
    }

private const val FIRST_TAB = 0
private const val CART_TAB = 1
private const val ORDERS_TAB = 2
private const val LAST_TAB = 3
