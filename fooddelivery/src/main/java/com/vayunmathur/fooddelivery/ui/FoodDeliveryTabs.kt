package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconPackage
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.NavBackStack

@Composable
internal fun FoodDeliveryTabs(
    backStack: NavBackStack<Route>,
    content: @Composable () -> Unit,
) {
    val discoverLabel = stringResource(R.string.tab_discover)
    val cartLabel = stringResource(R.string.tab_cart)
    val ordersLabel = stringResource(R.string.tab_orders)
    val locationLabel = stringResource(R.string.tab_location)
    val tabs =
        remember(discoverLabel, cartLabel, ordersLabel, locationLabel) {
            listOf<RouteTab<Route>>(
                RouteTab(Route.Home, discoverLabel, { IconSearch() }),
                RouteTab(Route.Cart, cartLabel, { IconShoppingCart() }),
                RouteTab(Route.Orders, ordersLabel, { IconPackage() }),
                RouteTab(Route.Account, locationLabel, { IconLocationOn() }),
            )
        }
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = Route.Loading,
    ) { content() }
}
