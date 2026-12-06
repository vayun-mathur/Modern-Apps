package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.vpn.platform.VpnViewModel

/** Top domains by data sibling route: its own destination, collecting only its flow. */
@Composable
fun LoggingTopDomainsPage(vm: VpnViewModel) {
    val domainsByBytes by vm.domainsByBytesFlow.collectAsState()
    TopDomainsLeaderboard(domainsByBytes)
}
