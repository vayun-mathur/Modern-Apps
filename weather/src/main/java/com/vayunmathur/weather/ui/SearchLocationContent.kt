package com.vayunmathur.weather.ui

// SCAFFOLD SEARCH EXCEPTION: dialog-local location search inside a DialogPage route's Surface; no scaffold host
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.formatTemperatureCompact
import com.vayunmathur.weather.network.GeocodingResult

/**
 * Stateless search-location dialog body: the query field and its result
 * rows. Split from SearchLocationPage (which owns the debounced geocode
 * lookup and the add-location action) so screenshot captures can render
 * it with fixed results.
 */
@Composable
fun SearchLocationContent(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<GeocodingResult>,
    searching: Boolean,
    temps: Map<Long, Double?>,
    tempUnit: TemperatureUnit,
    onPick: (GeocodingResult) -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .heightIn(min = 220.dp, max = 480.dp),
        ) {
            Text(
                stringResource(R.string.search_location),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.city_name_hint)) },
                leadingIcon = { IconSearch() },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 320.dp)) {
                when {
                    searching && results.isEmpty() -> {
                        Text("Loading…", modifier = Modifier.align(Alignment.Center))
                    }
                    query.isNotBlank() && results.isEmpty() && !searching -> {
                        Text(
                            stringResource(R.string.no_matches),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    else -> {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(results, key = { it.id }) { r ->
                                ListItem(
                                    colors = ListItemDefaults.colors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    ),
                                    content = { Text(r.name) },
                                    supportingContent = {
                                        val parts = listOfNotNull(r.admin1, r.country).filter { it.isNotBlank() }
                                        if (parts.isNotEmpty()) Text(parts.joinToString(", "))
                                    },
                                    trailingContent = {
                                        if (temps.containsKey(r.id)) {
                                            temps[r.id]?.let { temp ->
                                                Text(
                                                    formatTemperatureCompact(temp, tempUnit),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        } else {
                                            Text("Loading…")
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .clickable { onPick(r) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
