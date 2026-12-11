package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.vpn.platform.VpnViewModel

/** Top domains by data sibling route: its own destination, collecting only its flow. */
@Composable
fun LoggingTopDomainsPage(vm: VpnViewModel) {
    val domainsByBytes by vm.domainsByBytesFlow.collectAsStateWithLifecycle()
    TopDomainsLeaderboard(domainsByBytes)
}
