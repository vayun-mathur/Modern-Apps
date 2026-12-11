package com.vayunmathur.shop.ui

import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.shop.Route
import com.vayunmathur.shop.platform.ShopViewModel

/** True when a tab reset to [target] can run immediately (not already there, loading, or gated). */
internal fun Route?.canResetTo(target: Route): Boolean =
    this != target && this != Route.Loading && this != Route.ProfileSetup

/** Graph root for the current profile state: the gate until the profile validates, then Search. */
internal fun shopStartRoute(profileComplete: Boolean): Route = if (profileComplete) Route.Search else Route.ProfileSetup

/**
 * Enforces and lifts the profile gate once the profile has loaded:
 * - While incomplete, ensures an app tab navigated to during startup resets to
 *   [Route.ProfileSetup] (without touching [Route.Loading] or an active gate).
 * - Once complete, resets [Route.ProfileSetup] to [Route.Search] (later edits
 *   via the Profile tab leave the stack untouched).
 * Returns true when the stack was reset.
 */
internal fun applyShopProfileGate(
    backStack: NavBackStack<Route>,
    profileLoaded: Boolean,
    profileComplete: Boolean,
): Boolean {
    if (!profileLoaded) return false
    if (!profileComplete) {
        if (Route.ProfileSetup in backStack.backStack || Route.Loading in backStack.backStack) {
            return false
        }
        backStack.reset(Route.ProfileSetup)
        return true
    }
    if (Route.ProfileSetup !in backStack.backStack) return false
    backStack.reset(Route.Search)
    return true
}

/**
 * Applies a resolved deep-link route. While the profile is incomplete the
 * route is left unconsumed (returns false) so it still applies after the gate
 * lifts; the caller re-runs this when completeness changes. Returns true when
 * the route was applied and can be consumed.
 */
internal fun applyShopPendingRoute(
    backStack: NavBackStack<Route>,
    pendingRoute: Route?,
    profileComplete: Boolean,
): Boolean {
    val route = pendingRoute ?: return false
    if (!profileComplete) return false
    if (route == Route.Search) backStack.reset(Route.Search) else backStack.reset(Route.Search, route)
    return true
}

internal fun EntryProviderScope<Route>.shopEntries(
    backStack: NavBackStack<Route>,
    viewModel: ShopViewModel,
    context: android.content.Context,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        ShopLoadingScreen(
            query = viewModel.query,
            onQueryChange = viewModel::updateQuery,
        )
    }
    entry<Route.ProfileSetup> {
        ProfileScreen(viewModel, required = true)
    }
    entry<Route.Search>(metadata = ListPage() + SiblingPage()) {
        SearchScreen(
            viewModel = viewModel,
            onProductClick = { variantId, platformId, shopDomain ->
                backStack.add(Route.ProductDetail(variantId, platformId, shopDomain))
            },
        )
    }
    entry<Route.Cart>(metadata = SiblingPage()) {
        CartScreen(
            viewModel,
            onPayInApp = { platformId, shopDomain ->
                backStack.add(Route.EmbeddedCheckout(platformId, shopDomain))
            },
        )
    }
    entry<Route.Orders>(metadata = SiblingPage()) {
        LaunchedEffect(Unit) { viewModel.refreshTracking(context) }
        OrdersScreen(viewModel = viewModel)
    }
    entry<Route.Profile>(metadata = SiblingPage()) {
        ProfileScreen(viewModel, required = false)
    }
    entry<Route.ProductDetail>(metadata = ListDetailPage()) { route ->
        ProductScreen(
            viewModel = viewModel,
            variantId = route.variantId,
            platformId = route.platformId,
            shopDomain = route.shopDomain,
            onBack = { backStack.pop() },
            onPayInApp = { platformId, shopDomain ->
                backStack.add(Route.EmbeddedCheckout(platformId, shopDomain))
            },
        )
    }
    entry<Route.EmbeddedCheckout> { route ->
        EmbeddedCheckoutScreen(viewModel = viewModel, route = route, onClose = {
            if (backStack.backStack.lastOrNull() is Route.EmbeddedCheckout) backStack.pop()
        })
    }
}
