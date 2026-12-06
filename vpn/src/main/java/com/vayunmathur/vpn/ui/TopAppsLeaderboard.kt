package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.vpn.data.AppUsageSummary

/** The Top apps leaderboard content of the [com.vayunmathur.vpn.Route.LoggingTopApps] sibling route. */
@Composable
fun TopAppsLeaderboard(topApps: List<AppUsageSummary>) {
    Leaderboard(
        entries = topApps.map {
            LeaderboardEntry(
                key = it.packageName ?: it.appLabel,
                title = it.appLabel.ifBlank { it.packageName ?: "Unknown" },
                subtitle = it.packageName,
                value = formatBytes(it.totalBytes),
                weight = it.totalBytes,
            )
        },
        emptyText = "No traffic yet \u2014 connect the VPN and browse",
    )
}
