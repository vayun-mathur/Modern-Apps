package com.vayunmathur.vpn.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.domain.GeoCountry
import com.vayunmathur.vpn.domain.GeoServer
import com.vayunmathur.vpn.domain.filterGeoCountries
import com.vayunmathur.vpn.domain.flattenServers
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.ui.components.GeoServerRow
import com.vayunmathur.vpn.ui.components.rememberServerActivation

/**
 * Geo picker root (`Route.GeoPicker`): countries from imported `.mavpn`
 * bundles, with in-screen search. Drilling into a country is navigation
 * ([Route.GeoCountry]); tapping a search-hit server activates it through the
 * existing tunnel path, and tapping its card opens its normal detail route.
 */
@Composable
fun GeoPickerPage(backStack: NavBackStack<Route>, vm: VpnViewModel) {
    val countries by vm.geoCountries.collectAsState()
    val configs by vm.configs.collectAsState()
    val activate = rememberServerActivation(vm)
    GeoPickerContent(
        countries = countries,
        onCountryClick = { backStack.add(Route.GeoCountry(it)) },
        onServerConnect = { server ->
            configs.firstOrNull { it.id == server.configId }?.let { activate(it) }
        },
        onServerOpen = { backStack.add(Route.Detail(it.configId)) },
        onNavigateBack = { backStack.pop() },
    )
}

/**
 * The geo picker itself, stateless apart from the search query (in-screen
 * filter state): countries and configs are passed in, so the picker renders
 * identically from the ViewModel (in [GeoPickerPage]) or from literal
 * fixtures (the `src/screenshotTest` capture for `Route.GeoPicker`).
 */
@Composable
internal fun GeoPickerContent(
    countries: List<GeoCountry>,
    onCountryClick: (String) -> Unit,
    onServerConnect: (GeoServer) -> Unit,
    onServerOpen: (GeoServer) -> Unit,
    onNavigateBack: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = filterGeoCountries(countries, query)

    LazyListScaffold(
        title = stringResource(R.string.geo_picker_title),
        navigationIcon = { IconNavigation(onNavigateBack) },
        search = ScaffoldSearch(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(UiR.string.search),
        ),
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            countries.isEmpty() -> item {
                Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.geo_no_bundles),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            filtered.isEmpty() -> item {
                Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.geo_no_matches),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            query.isNotBlank() -> items(filtered.flattenServers(), key = { it.configId }) { server ->
                GeoServerRow(
                    server = server,
                    onConnect = { onServerConnect(server) },
                    onOpen = { onServerOpen(server) },
                )
            }
            else -> items(filtered, key = { it.countryCode }) { country ->
                Card(
                    Modifier.fillMaxWidth().clickable { onCountryClick(country.countryCode) },
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        "${country.flag} ${country.countryName}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 2.dp),
                    )
                    Text(
                        pluralStringResource(R.plurals.geo_server_count, country.serverCount, country.serverCount),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(16.dp, 0.dp, 16.dp, 12.dp),
                    )
                }
            }
        }
    }
}
