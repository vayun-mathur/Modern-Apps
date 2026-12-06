package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.siblingRouteForIndex
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.platform.VpnViewModel

/** Legacy `Route.Logging(tab)` deep link: resolve to the sibling route and replace itself with it. */
@Composable
fun LoggingRedirectPage(backStack: NavBackStack<Route>, vm: VpnViewModel, tab: Int) {
    val target = siblingRouteForIndex(LOGGING_SIBLINGS, tab)
    LaunchedEffect(target) {
        if (backStack.last() != target) backStack.setLast(target)
    }
    // Render the resolved leaderboard while the redirect lands, so the
    // deep-linked sibling is what the user sees from the first frame.
    when (target) {
        Route.LoggingTopApps -> LoggingTopAppsPage(vm)
        Route.LoggingMostVisited -> LoggingMostVisitedPage(vm)
        else -> LoggingTopDomainsPage(vm)
    }
}
