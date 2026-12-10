package com.vayunmathur.shop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconReceipt
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.shop.platform.ShopViewModel
import com.vayunmathur.shop.ui.applyShopProfileGate
import com.vayunmathur.shop.ui.shopEntries
import com.vayunmathur.shop.ui.ShopLinkEffect
import com.vayunmathur.shop.ui.ShopNotificationPermissionEffect
import com.vayunmathur.shop.ui.shopStartRoute

@Composable
fun Navigation(
    viewModel: ShopViewModel,
    ordersRequest: Int = 0,
    cartRequest: Int = 0,
    linkRequest: Pair<Int, String>? = null,
) {
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.observeProfile(context)
        viewModel.loadCart(context)
        viewModel.loadOrders(context)
    }
    // Start on Route.Loading until initial local profile, cart, and order stores
    // hydrate, then resolve in place to Search (for a valid saved profile) or
    // ProfileSetup so already-set-up users never see a ProfileSetup flash.
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { shopStartRoute(viewModel.profileComplete) },
    )
    LaunchedEffect(viewModel.profileLoaded, viewModel.profileComplete, backStack.backStack.lastOrNull()) {
        applyShopProfileGate(backStack, viewModel.profileLoaded, viewModel.profileComplete)
    }
    // A later Orders link: direct sibling reset (no ViewModel route handoff).
    // While loading or gated the reset is deferred — once Loading resolves or
    // the gate lifts to Search, this effect re-runs on the stack change.
    LaunchedEffect(ordersRequest, backStack.backStack.lastOrNull()) {
        val top = backStack.backStack.lastOrNull()
        if (ordersRequest > 0 && top != Route.Orders &&
            top != Route.Loading && top != Route.ProfileSetup
        ) {
            backStack.reset(Route.Orders)
        }
    }
    // Assistant cart handoff (shop://cart): same deferred-until-ready/ungated reset.
    LaunchedEffect(cartRequest, backStack.backStack.lastOrNull()) {
        val top = backStack.backStack.lastOrNull()
        if (cartRequest > 0 && top != Route.Cart &&
            top != Route.Loading && top != Route.ProfileSetup
        ) {
            backStack.reset(Route.Cart)
        }
    }
    // Merchant links resolve in the ViewModel, which calls back with the destination;
    // this is the direct backStack call that replaces the old pendingRoute effect.
    // While loading or gated, the link is left unconsumed and applies once ready.
    ShopLinkEffect(viewModel, backStack, linkRequest)
    ShopNotificationPermissionEffect(viewModel, context)
    if (backStack.backStack.lastOrNull() == Route.ProfileSetup) {
        // Gate up: no tab bar — the required profile form is the whole graph.
        MainNavigation(backStack) { shopEntries(backStack, viewModel, context) }
        return
    }
    val tabs = listOf<RouteTab<Route>>(
        RouteTab(Route.Search, stringResource(R.string.search)) { IconSearch() },
        RouteTab(Route.Cart, stringResource(R.string.cart)) { IconShoppingCart() },
        RouteTab(Route.Orders, stringResource(R.string.orders)) { IconReceipt() },
        RouteTab(Route.Profile, stringResource(R.string.profile_title)) { IconPerson() },
    )
    // Route-backed tabs: selecting a tab resets the stack to that sibling route.
    // MainNavigation is hosted in the content slot, so detail/checkout destinations
    // pushed over a tab render here with no tab selected, and each entry keeps its
    // own rememberSaveable state under its route.
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = Route.Loading,
    ) {
        MainNavigation(backStack) { shopEntries(backStack, viewModel, context) }
    }
}

