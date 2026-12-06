package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.SwipeRouteHost
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.data.AppUsageSummary
import com.vayunmathur.vpn.data.DomainBytesSummary
import com.vayunmathur.vpn.data.DomainCountSummary

/** Test host for the Logging sibling routes, mirroring `VpnTabs`' chrome. */
@Composable
fun LoggingSiblingHost(
    backStack: NavBackStack<Route>,
    topApps: List<AppUsageSummary>,
    domainsByCount: List<DomainCountSummary>,
    domainsByBytes: List<DomainBytesSummary>,
    onDeleteAllLogsRequest: () -> Unit = {},
) {
    SwipeRouteHost(
        backStack = backStack,
        tabs = LOGGING_SIBLINGS.mapIndexed { index, route -> RouteTab(route, LOGGING_TABS[index]) },
        topBar = {
            TopAppBar(
                title = {},
                actions = {
                    IconButton(onClick = onDeleteAllLogsRequest) { IconDelete() }
                },
            )
        },
    ) { route ->
        when (route) {
            Route.LoggingMostVisited -> MostVisitedLeaderboard(domainsByCount)
            Route.LoggingTopDomains -> TopDomainsLeaderboard(domainsByBytes)
            else -> TopAppsLeaderboard(topApps)
        }
    }
}
