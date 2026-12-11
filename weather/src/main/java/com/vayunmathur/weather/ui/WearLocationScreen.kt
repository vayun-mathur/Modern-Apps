package com.vayunmathur.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.WearWindUnit
import com.vayunmathur.weather.domain.wearConditionLabel
import com.vayunmathur.weather.domain.wearDayLabel
import com.vayunmathur.weather.domain.wearHourLabel
import com.vayunmathur.weather.domain.wearTemp
import com.vayunmathur.weather.domain.wearWind
import com.vayunmathur.weather.platform.rememberUse24Hour
import com.vayunmathur.weather.platform.systemWearTemperatureUnit
import com.vayunmathur.weather.platform.systemWearWindUnit
import com.vayunmathur.weather.sync.WearLinkBridge
import kotlinx.coroutines.launch
import com.vayunmathur.library.ui.R as UiR

@Composable
fun WearLocationScreen(
    store: WearWeatherStore,
    locationId: Long,
) {
    val s by store.snapshot.collectAsState()
    val loc = s.locations.firstOrNull { it.locationId == locationId } ?: s.locations.firstOrNull()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val tempUnit = remember(cfg) { systemWearTemperatureUnit() }
    val windUnit = remember(cfg) { systemWearWindUnit() }
    val is24Hour = rememberUse24Hour()
    WearLocationContent(
        location = loc,
        tempUnit = tempUnit,
        windUnit = windUnit,
        is24Hour = is24Hour,
        onOpenOnPhone = {
            scope.launch { WearLinkBridge.get(ctx).sendMessage("/weather/open-on-phone", ByteArray(0)) }
        },
    )
}

@Composable
internal fun WearLocationContent(
    location: WearWeatherLocation?,
    tempUnit: WearTemperatureUnit = WearTemperatureUnit.Celsius,
    windUnit: WearWindUnit = WearWindUnit.KmH,
    is24Hour: Boolean = true,
    onOpenOnPhone: () -> Unit = {},
) {
    val listState = rememberScalingLazyListState()
    ScalingLazyColumn(state = listState) {
        if (location == null) {
            item {
                Text(
                    text = stringResource(R.string.wear_empty),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    text = location.name.ifBlank { stringResource(UiR.string.location) },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .semantics { heading() },
                )
            }
            location.current?.let { c ->
                item {
                    Text(
                        text = "${wearTemp(c.temperatureC, tempUnit)} ${wearConditionLabel(c.weatherCode)}",
                        style = MaterialTheme.typography.title2,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
                item {
                    val feelsText = stringResource(R.string.feels_like, wearTemp(c.apparentTemperatureC, tempUnit))
                    Text(
                        text = "$feelsText · ${c.humidityPercent}% · ${wearWind(c.windSpeedKmh, windUnit)}",
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            if (location.hourly.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.wear_hourly),
                        style = MaterialTheme.typography.caption1,
                        textAlign = TextAlign.Center,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .semantics { heading() },
                    )
                }
                items(location.hourly) { h ->
                    WearForecastRow(
                        leading = wearHourLabel(h.timeIso, is24Hour = is24Hour),
                        trailing = wearTemp(h.temperatureC, tempUnit),
                        secondary = "${wearConditionLabel(h.weatherCode)} ${h.precipitationProbabilityPercent}%",
                    )
                }
            }
            if (location.daily.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.wear_daily),
                        style = MaterialTheme.typography.caption1,
                        textAlign = TextAlign.Center,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .semantics { heading() },
                    )
                }
                items(location.daily) { d ->
                    WearForecastRow(
                        leading = wearDayLabel(d.dateIso),
                        trailing = "${wearTemp(d.temperatureMinC, tempUnit)}–${wearTemp(d.temperatureMaxC, tempUnit)}",
                        secondary = "${wearConditionLabel(d.weatherCode)} ${d.precipitationProbabilityMaxPercent}%",
                    )
                }
            }
        }
        wearOpenOnPhoneItem(
            onClick = onOpenOnPhone,
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
        )
    }
}

@Composable
private fun WearForecastRow(
    leading: String,
    trailing: String,
    secondary: String,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.surface)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = leading,
                style = MaterialTheme.typography.button,
                color = MaterialTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = trailing,
                style = MaterialTheme.typography.button,
                color = MaterialTheme.colors.onSurface,
                maxLines = 1,
            )
        }
        Text(
            text = secondary,
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
