package com.vayunmathur.vpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.domain.GeoServer
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.ui.components.GeoServerRow
import com.vayunmathur.vpn.ui.components.rememberServerActivation

/**
 * Geo picker city (`Route.GeoCity`): its servers, each showing its endpoint.
 * Selecting a server activates that config through the existing tunnel path;
 * tapping its card opens the normal tunnel detail route.
 */
@Composable
fun GeoCityPage(backStack: NavBackStack<Route>, vm: VpnViewModel, countryCode: String, city: String) {
    val countries by vm.geoCountries.collectAsState()
    val configs by vm.configs.collectAsState()
    val activate = rememberServerActivation(vm)
    val geoCity = countries.firstOrNull { it.countryCode == countryCode }
        ?.cities?.firstOrNull { it.city == city }
    GeoCityContent(
        city = city,
        servers = geoCity?.servers,
        onServerConnect = { server ->
            configs.firstOrNull { it.id == server.configId }?.let { activate(it) }
        },
        onServerOpen = { backStack.add(Route.Detail(it.configId)) },
        onNavigateBack = { backStack.pop() },
    )
}

/**
 * The city page itself, stateless: the servers are passed in, so it renders
 * identically from the ViewModel (in [GeoCityPage]) or from literal fixtures
 * (the `src/screenshotTest` capture for `Route.GeoCity`).
 */
@Composable
internal fun GeoCityContent(
    city: String,
    servers: List<GeoServer>?,
    onServerConnect: (GeoServer) -> Unit,
    onServerOpen: (GeoServer) -> Unit,
    onNavigateBack: () -> Unit = {},
) {
    LazyListScaffold(
        title = city,
        navigationIcon = { IconNavigation(onNavigateBack) },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (servers.isNullOrEmpty()) {
            item {
                Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.geo_no_matches),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            items(servers, key = { it.configId }) { server ->
                GeoServerRow(
                    server = server,
                    onConnect = { onServerConnect(server) },
                    onOpen = { onServerOpen(server) },
                )
            }
        }
    }
}
