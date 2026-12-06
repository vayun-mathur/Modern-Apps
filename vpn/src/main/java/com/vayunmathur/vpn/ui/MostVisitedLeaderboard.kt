package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.vpn.data.DomainCountSummary

/** The Most visited leaderboard content of the [com.vayunmathur.vpn.Route.LoggingMostVisited] sibling route. */
@Composable
fun MostVisitedLeaderboard(domainsByCount: List<DomainCountSummary>) {
    Leaderboard(
        entries = domainsByCount.map {
            LeaderboardEntry(
                key = it.domain,
                title = it.domain,
                subtitle = null,
                value = "${it.totalCount} req",
                weight = it.totalCount,
                monospaceTitle = true,
            )
        },
        emptyText = "No domains yet \u2014 connect the VPN and browse",
    )
}
