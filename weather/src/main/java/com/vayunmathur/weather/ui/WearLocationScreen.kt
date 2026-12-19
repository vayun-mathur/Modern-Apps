package com.vayunmathur.weather.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.domain.WearPrecipitationUnit
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.computeWearSolarInfo
import com.vayunmathur.weather.domain.wearEpochTimeLabel
import com.vayunmathur.weather.platform.rememberUse24Hour
import com.vayunmathur.weather.platform.systemWearPrecipitationUnit
import com.vayunmathur.weather.platform.systemWearTemperatureUnit
import com.vayunmathur.weather.sync.WearLinkBridge
import kotlinx.coroutines.launch

/**
 * Watch weather home screen matching Pixel Weather's exact vertical card feed:
 * city header, hero current-weather capsule, brief 4-hour hourly card, brief
 * 4-day forecast card, AQI / Precipitation / Pollen / Solar / UV metric cards,
 * last-updated timestamp, locations switcher (when >1 saved city), and Open on phone.
 */
@Composable
fun WearLocationScreen(
    store: WearWeatherStore,
    locationId: Long?,
    onOpenForecast: (Long, Int) -> Unit,
    onOpenLocations: () -> Unit,
) {
    val s by store.snapshot.collectAsState()
    val loc =
        locationId?.let { id -> s.locations.firstOrNull { it.locationId == id } }
            ?: s.locations.firstOrNull()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg = LocalConfiguration.current
    val tempUnit = remember(cfg) { systemWearTemperatureUnit() }
    val precipUnit = remember(cfg) { systemWearPrecipitationUnit() }
    val is24Hour = rememberUse24Hour()

    WearLocationContent(
        location = loc,
        locationCount = s.locations.size,
        tempUnit = tempUnit,
        precipUnit = precipUnit,
        is24Hour = is24Hour,
        onOpenForecast = { tab ->
            if (loc != null) onOpenForecast(loc.locationId, tab)
        },
        onOpenLocations = onOpenLocations,
        onOpenOnPhone = {
            scope.launch { WearLinkBridge.get(ctx).sendMessage("/weather/open-on-phone", ByteArray(0)) }
        },
    )
}

@Composable
internal fun WearLocationContent(
    location: WearWeatherLocation?,
    locationCount: Int = 1,
    tempUnit: WearTemperatureUnit = WearTemperatureUnit.Celsius,
    precipUnit: WearPrecipitationUnit = WearPrecipitationUnit.Millimeters,
    is24Hour: Boolean = true,
    onOpenForecast: (Int) -> Unit,
    onOpenLocations: () -> Unit,
    onOpenOnPhone: () -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        autoCentering = null,
        contentPadding = PaddingValues(top = 18.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (location == null) {
            item(key = "empty") {
                Text(
                    text = stringResource(R.string.wear_empty),
                    color = WearWeatherPalette.TextSecondary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.85f).padding(vertical = 12.dp),
                )
            }
        } else {
            val today = location.daily.firstOrNull()
            val tomorrow = location.daily.getOrNull(1)
            val current = location.current

            item(key = "city") {
                val cityModifier =
                    Modifier
                        .fillMaxWidth(0.896f)
                        .clip(RoundedCornerShape(16.dp))
                        .let { base ->
                            if (locationCount > 1) base.clickable(onClick = onOpenLocations) else base
                        }
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                Row(
                    modifier = cityModifier,
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (location.isPrimary) {
                        IconLocationOn(
                            modifier = Modifier.size(14.dp),
                            tint = WearWeatherPalette.Accent,
                        )
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(
                        text = location.name.ifBlank { stringResource(R.string.location) },
                        color = WearWeatherPalette.TextPrimary,
                        fontSize = 16.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }

            if (current != null) {
                item(key = "current") {
                    WearCurrentWeatherCard(
                        current = current,
                        today = today,
                        tempUnit = tempUnit,
                    )
                }
            }

            if (location.hourly.isNotEmpty()) {
                item(key = "hourly_brief") {
                    WearBriefHourlyCard(
                        hourly = location.hourly,
                        tempUnit = tempUnit,
                        is24Hour = is24Hour,
                        onClick = { onOpenForecast(0) },
                    )
                }
            }

            if (location.daily.isNotEmpty()) {
                item(key = "daily_brief") {
                    WearBriefDailyCard(
                        daily = location.daily,
                        tempUnit = tempUnit,
                        onClick = { onOpenForecast(1) },
                    )
                }
            }

            val aqi = current?.usAqi
            if (aqi != null) {
                item(key = "aqi") {
                    WearAqiCard(usAqi = aqi)
                }
            }

            if (current != null) {
                val precipMm = current.precipitationMm ?: today?.precipitationSumMm ?: 0.0
                item(key = "precipitation") {
                    WearPrecipitationCard(
                        precipitationMm = precipMm,
                        weatherCode = current.weatherCode,
                        unit = precipUnit,
                    )
                }
            }

            if (
                current != null &&
                (current.grassPollen != null || current.treePollen != null || current.weedPollen != null)
            ) {
                item(key = "pollen") {
                    WearPollenCard(
                        grassPollen = current.grassPollen,
                        treePollen = current.treePollen,
                        weedPollen = current.weedPollen,
                    )
                }
            }

            val solar =
                current?.let { cur ->
                    computeWearSolarInfo(
                        currentTimeIso = cur.timeIso,
                        today = today,
                        tomorrow = tomorrow,
                    )
                }
            if (solar != null) {
                item(key = "solar") {
                    WearSolarCard(solar = solar, is24Hour = is24Hour)
                }
            }

            val uv = current?.uvIndex ?: today?.uvIndexMax
            if (uv != null && uv.isFinite()) {
                item(key = "uv") {
                    WearUvCard(uvIndex = uv)
                }
            }

            if (location.fetchedAtMillis > 0L) {
                val updated = wearEpochTimeLabel(location.fetchedAtMillis, location.timezone, is24Hour = is24Hour)
                if (updated.isNotBlank()) {
                    item(key = "updated") {
                        Text(
                            text = stringResource(R.string.wear_updated_at, updated),
                            color = WearWeatherPalette.TextMuted,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(0.85f).padding(top = 6.dp, bottom = 2.dp),
                        )
                    }
                }
            }

            if (locationCount > 1) {
                item(key = "locations_button") {
                    Spacer(Modifier.height(4.dp))
                    WearFilledButton(
                        label = stringResource(R.string.locations),
                        onClick = onOpenLocations,
                        icon = { IconLocationOn(tint = LocalContentColor.current) },
                        containerColor = WearWeatherPalette.CardSurface,
                        contentColor = WearWeatherPalette.TextPrimary,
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
