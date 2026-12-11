package com.vayunmathur.weather.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearConditionLabel
import com.vayunmathur.weather.domain.wearTemp
import com.vayunmathur.weather.platform.systemWearTemperatureUnit
import com.vayunmathur.library.ui.R as UiR

@Composable
fun WearLocationsScreen(
    store: WearWeatherStore,
    onOpen: (Long) -> Unit,
) {
    val s by store.snapshot.collectAsState()
    val tempUnit = remember(LocalConfiguration.current) { systemWearTemperatureUnit() }
    WearLocationsContent(snapshot = s, onOpen = onOpen, tempUnit = tempUnit)
}

/**
 * Stateless locations body behind [WearLocationsScreen]: the snapshot is a
 * parameter, so Compose previews (src/screenshotTest) render a literal fixture
 * with no store or phone.
 */
@Composable
internal fun WearLocationsContent(
    snapshot: WearWeatherSnapshot,
    onOpen: (Long) -> Unit,
    tempUnit: WearTemperatureUnit = WearTemperatureUnit.Celsius,
) {
    val st = rememberScalingLazyListState()
    val fallbackName = stringResource(UiR.string.location)
    val noDataText = stringResource(R.string.no_data_yet)
    ScalingLazyColumn(state = st) {
        item {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { heading() },
            )
        }
        if (snapshot.locations.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(snapshot.locations, key = { it.locationId }) { loc ->
                val summary =
                    loc.current?.let {
                        "${wearTemp(it.temperatureC, tempUnit)} ${wearConditionLabel(it.weatherCode)}"
                    } ?: noDataText
                Chip(
                    onClick = { onOpen(loc.locationId) },
                    label = {
                        Text(
                            text = loc.name.ifBlank { fallbackName },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = summary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            if (snapshot.truncated) {
                item {
                    Text(
                        text = stringResource(R.string.wear_truncated),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}
