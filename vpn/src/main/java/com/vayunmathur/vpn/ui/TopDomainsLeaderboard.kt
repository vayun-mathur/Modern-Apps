package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.vpn.data.DomainBytesSummary

/** The Top domains leaderboard content of the [com.vayunmathur.vpn.Route.LoggingTopDomains] sibling route. */
@Composable
fun TopDomainsLeaderboard(domainsByBytes: List<DomainBytesSummary>) {
    Leaderboard(
        entries = domainsByBytes.map {
            LeaderboardEntry(
                key = it.domain,
                title = it.domain,
                subtitle = null,
                value = formatBytes(it.totalBytes),
                weight = it.totalBytes,
                monospaceTitle = true,
            )
        },
        emptyText = "No domains yet \u2014 connect the VPN and browse",
    )
}
