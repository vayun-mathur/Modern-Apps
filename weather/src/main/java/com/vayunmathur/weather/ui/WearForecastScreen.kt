package com.vayunmathur.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearEpochTimeLabel
import com.vayunmathur.weather.platform.rememberUse24Hour
import com.vayunmathur.weather.platform.systemWearTemperatureUnit

/**
 * Tabbed hourly / daily forecast detail screen matching Pixel Weather's watch
 * detail view: segmented pill tab bar (Hourly | Daily), section title,
 * highlighted "Now" / "Today" lead card, and grouped 52 dp forecast rows.
 */
@Composable
fun WearForecastScreen(
    store: WearWeatherStore,
    locationId: Long,
    initialTab: Int = 0,
) {
    val snap by store.snapshot.collectAsState()
    val location = snap.locations.firstOrNull { it.locationId == locationId } ?: snap.locations.firstOrNull()
    val cfg = LocalConfiguration.current
    val tempUnit = remember(cfg) { systemWearTemperatureUnit() }
    val is24Hour = rememberUse24Hour()
    var selectedTab by rememberSaveable(locationId, initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }

    WearForecastContent(
        location = location,
        selectedTab = selectedTab,
        onSelectTab = { selectedTab = it },
        tempUnit = tempUnit,
        is24Hour = is24Hour,
    )
}

@Composable
internal fun WearForecastContent(
    location: WearWeatherLocation?,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    tempUnit: WearTemperatureUnit = WearTemperatureUnit.Celsius,
    is24Hour: Boolean = true,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val isLargeWatch = LocalConfiguration.current.screenWidthDp >= 225

    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        autoCentering = null,
        contentPadding = PaddingValues(top = 18.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "tab_bar") {
            WearForecastTabBar(
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
            )
        }
        item(key = "tab_header") {
            val headingText =
                if (selectedTab == 0) {
                    stringResource(R.string.hourly_forecast)
                } else {
                    stringResource(R.string.daily_forecast)
                }
            Text(
                text = headingText,
                color = WearWeatherPalette.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth(0.896f)
                        .padding(top = 4.dp, bottom = 4.dp)
                        .semantics { heading() },
            )
        }

        if (location == null) {
            item(key = "empty") {
                Text(
                    text = stringResource(R.string.wear_empty),
                    color = WearWeatherPalette.TextSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.85f).padding(vertical = 8.dp),
                )
            }
        } else if (selectedTab == 0) {
            val hours = location.hourly
            itemsIndexed(hours, key = { idx, h -> "h_${idx}_${h.timeIso}" }) { idx, hour ->
                if (idx == 0) {
                    WearNowHourlyHeroRow(
                        hour = hour,
                        tempUnit = tempUnit,
                        isLargeWatch = isLargeWatch,
                        isOnly = hours.size == 1,
                    )
                } else {
                    WearHourlyDetailRow(
                        hour = hour,
                        tempUnit = tempUnit,
                        is24Hour = is24Hour,
                        isLast = idx == hours.lastIndex,
                    )
                }
            }
        } else {
            val days = location.daily
            itemsIndexed(days, key = { idx, d -> "d_${idx}_${d.dateIso}" }) { idx, day ->
                if (idx == 0) {
                    WearTodayDailyHeroRow(
                        day = day,
                        tempUnit = tempUnit,
                        isLargeWatch = isLargeWatch,
                        isOnly = days.size == 1,
                    )
                } else {
                    WearDailyDetailRow(
                        day = day,
                        tempUnit = tempUnit,
                        isLast = idx == days.lastIndex,
                    )
                }
            }
        }

        if (location != null && location.fetchedAtMillis > 0L) {
            val updated = wearEpochTimeLabel(location.fetchedAtMillis, location.timezone, is24Hour = is24Hour)
            if (updated.isNotBlank()) {
                item(key = "updated") {
                    Text(
                        text = stringResource(R.string.wear_updated_at, updated),
                        color = WearWeatherPalette.TextMuted,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(0.85f).padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WearForecastTabBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
) {
    val hourlyDesc = stringResource(R.string.hourly_forecast)
    val dailyDesc = stringResource(R.string.daily_forecast)
    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(26.dp))
                .background(WearWeatherPalette.CardSurface)
                .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WearForecastTabButton(
            isSelected = selectedTab == 0,
            description = hourlyDesc,
            onClick = { onSelectTab(0) },
        ) { tint ->
            IconSchedule(modifier = Modifier.size(18.dp), tint = tint)
        }
        WearForecastTabButton(
            isSelected = selectedTab == 1,
            description = dailyDesc,
            onClick = { onSelectTab(1) },
        ) { tint ->
            IconCalendar(modifier = Modifier.size(18.dp), tint = tint)
        }
    }
}

@Composable
private fun WearForecastTabButton(
    isSelected: Boolean,
    description: String,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val bg = if (isSelected) WearWeatherPalette.Accent else Color.Transparent
    val fg = if (isSelected) WearWeatherPalette.OnAccent else WearWeatherPalette.TextSecondary
    Box(
        modifier =
            Modifier
                .width(50.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(bg)
                .semantics {
                    contentDescription = description
                    selected = isSelected
                }
                .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        icon(fg)
    }
}
