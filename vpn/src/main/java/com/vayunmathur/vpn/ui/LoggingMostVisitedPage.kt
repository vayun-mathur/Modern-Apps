package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.vpn.platform.VpnViewModel

/** Most visited sibling route: its own destination, collecting only its flow. */
@Composable
fun LoggingMostVisitedPage(vm: VpnViewModel) {
    val domainsByCount by vm.domainsByCountFlow.collectAsState()
    MostVisitedLeaderboard(domainsByCount)
}
