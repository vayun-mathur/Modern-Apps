package com.vayunmathur.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearTemp
import com.vayunmathur.weather.platform.systemWearTemperatureUnit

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
    val st = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val fallbackName = stringResource(R.string.location)
    val noDataText = stringResource(R.string.no_data_yet)
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = st,
        autoCentering = null,
        contentPadding = PaddingValues(top = 22.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "header") {
            Text(
                text = stringResource(R.string.locations),
                color = WearWeatherPalette.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth(0.896f)
                        .padding(bottom = 4.dp)
                        .semantics { heading() },
            )
        }
        if (snapshot.locations.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = stringResource(R.string.wear_empty),
                    color = WearWeatherPalette.TextSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.85f).padding(vertical = 8.dp),
                )
            }
        } else {
            items(snapshot.locations, key = { it.locationId }) { loc ->
                WearLocationPickerCard(
                    loc = loc,
                    fallbackName = fallbackName,
                    noDataText = noDataText,
                    tempUnit = tempUnit,
                    onClick = { onOpen(loc.locationId) },
                )
            }
            if (snapshot.truncated) {
                item(key = "truncated") {
                    Text(
                        text = stringResource(R.string.wear_truncated),
                        color = WearWeatherPalette.TextMuted,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(0.85f).padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WearLocationPickerCard(
    loc: WearWeatherLocation,
    fallbackName: String,
    noDataText: String,
    tempUnit: WearTemperatureUnit,
    onClick: () -> Unit,
) {
    val current = loc.current
    val today = loc.daily.firstOrNull()
    Row(
        modifier =
            Modifier
                .fillMaxWidth(0.896f)
                .clip(RoundedCornerShape(24.dp))
                .background(WearWeatherPalette.CardSurface)
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (current != null) {
            WearConditionIcon(code = current.weatherCode, isDay = current.isDay, size = 24.dp)
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = loc.name.ifBlank { fallbackName },
                color = WearWeatherPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary =
                if (current != null) {
                    stringResource(wearConditionStringRes(current.weatherCode))
                } else {
                    noDataText
                }
            Text(
                text = secondary,
                color = WearWeatherPalette.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (current != null) {
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = wearTemp(current.temperatureC, tempUnit),
                    color = WearWeatherPalette.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (today != null) {
                    Text(
                        text = "${wearTemp(today.temperatureMaxC, tempUnit)}/${wearTemp(today.temperatureMinC, tempUnit)}",
                        color = WearWeatherPalette.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
