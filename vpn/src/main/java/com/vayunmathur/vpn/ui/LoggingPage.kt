package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.platform.VpnViewModel

/** The Logging sibling routes, in swipe order. */
internal val LOGGING_SIBLINGS: List<Route> =
    listOf(Route.LoggingTopApps, Route.LoggingMostVisited, Route.LoggingTopDomains)

/** Top apps sibling route: its own destination, collecting only its flow. */
@Composable
fun LoggingTopAppsPage(vm: VpnViewModel) {
    val topApps by vm.topAppsFlow.collectAsStateWithLifecycle()
    TopAppsLeaderboard(topApps)
}
