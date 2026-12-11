package com.vayunmathur.vpn.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.domain.GeoCountry
import com.vayunmathur.vpn.platform.VpnViewModel

/** Geo picker country (`Route.GeoCountry`): its cities; tapping a city is navigation. */
@Composable
fun GeoCountryPage(
    backStack: NavBackStack<Route>,
    vm: VpnViewModel,
    countryCode: String,
) {
    val countries by vm.geoCountries.collectAsStateWithLifecycle()
    val country = countries.firstOrNull { it.countryCode == countryCode }
    GeoCountryContent(
        country = country,
        countryCode = countryCode,
        onCityClick = { backStack.add(Route.GeoCity(countryCode, it)) },
        onNavigateBack = { backStack.pop() },
    )
}

/**
 * The country page itself, stateless: the country is passed in, so it renders
 * identically from the ViewModel (in [GeoCountryPage]) or from literal
 * fixtures (the `src/screenshotTest` capture for `Route.GeoCountry`).
 */
@Composable
internal fun GeoCountryContent(
    country: GeoCountry?,
    countryCode: String,
    onCityClick: (String) -> Unit,
    onNavigateBack: () -> Unit = {},
) {
    AppScaffold(
        title = if (country != null) "${country.flag} ${country.countryName}" else countryCode,
        navigationIcon = { IconNavigation(onNavigateBack) },
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (country == null || country.cities.isEmpty()) {
                    item {
                        Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                stringResource(R.string.geo_no_matches),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                } else {
                    items(country.cities, key = { it.city }) { city ->
                        val openLabel = stringResource(R.string.open_city_a11y, city.city)
                        Card(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(onClickLabel = openLabel) { onCityClick(city.city) },
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Text(
                                city.city,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 2.dp),
                            )
                            Text(
                                pluralStringResource(R.plurals.geo_server_count, city.servers.size, city.servers.size),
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
    }
}
