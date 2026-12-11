package com.vayunmathur.weather.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.formatTemperatureCompact
import com.vayunmathur.weather.domain.weatherConditionForCode
import com.vayunmathur.weather.network.Daily
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import com.vayunmathur.library.ui.R as UiR

/**
 * Direct port of WeatherMaster's `DailyCard`. `Surface(extraLarge, surface,
 * shadowElevation = 2.dp)` containing [CardsHeader] + a `LazyRow` of
 * 210 dp × 65 dp pill `DailyItem`s with 6 dp spacing. Each item shows
 * max/min temps on top, weather icon + precip% + weekday on the bottom.
 */
@Composable
fun DailyCard(
    daily: Daily,
    tempUnit: TemperatureUnit,
    selectedIsoDate: String? = null,
    onDaySelected: (String) -> Unit = {},
    /** ISO `yyyy-MM-dd` of today in the location's zone; that card gets an outline. */
    todayIsoDate: String? = null,
) {
    if (daily.time.isEmpty()) return

    // Open scrolled so today is visible with history to its left.
    val todayIdx = daily.time.indexOf(todayIsoDate).takeIf { it >= 0 } ?: 0
    val listState = rememberLazyListState()
    LaunchedEffect(todayIdx, daily.time.size) {
        if (todayIdx > 0) listState.scrollToItem((todayIdx - 1).coerceAtLeast(0))
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraLarge,
        shadowElevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            CardsHeader(text = stringResource(R.string.daily_forecast), icon = { m, c -> IconCalendar(m, c) })
            Spacer(Modifier.height(14.dp))
            LazyRow(
                state = listState,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                items(daily.time.size, key = { "${daily.time[it]}_$it" }) { index ->
                    val date = daily.time.getOrNull(index)
                    val hi = daily.temperatureMax.getOrNull(index) ?: 0.0
                    val lo = daily.temperatureMin.getOrNull(index) ?: 0.0
                    val code = daily.weatherCode.getOrNull(index) ?: 0
                    val precip = daily.precipitationProbabilityMax.getOrNull(index) ?: 0
                    val isToday = date != null && date == todayIsoDate
                    val condition = weatherConditionForCode(code)

                    DailyItem(
                        weekday = if (isToday) stringResource(UiR.string.today) else dayLabel(date),
                        maxTemp = hi,
                        minTemp = lo,
                        icon = condition.iconContent(true),
                        conditionLabel = stringResource(condition.label),
                        precipitationProbability = precip,
                        tempUnit = tempUnit,
                        isSelected = date != null && date == selectedIsoDate,
                        isToday = isToday,
                        onClick = { if (date != null) onDaySelected(date) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DailyItem(
    weekday: String,
    maxTemp: Double,
    minTemp: Double,
    icon: @Composable (Modifier, Color) -> Unit,
    conditionLabel: String,
    precipitationProbability: Int,
    tempUnit: TemperatureUnit,
    isSelected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit,
) {
    val containerColor =
        if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
    Surface(
        modifier = Modifier.semantics { selected = isSelected },
        color = containerColor,
        shape = CircleShape,
        border = if (isToday) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
        onClick = onClick,
    ) {
        val onColor =
            if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        val mutedColor =
            if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer.copy(
                    alpha = 0.8f,
                )
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        val accentColor =
            if (isSelected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.primary
            }
        Column(
            modifier =
                Modifier
                    .heightIn(min = 210.dp)
                    .widthIn(min = 65.dp)
                    .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    formatTemperatureCompact(maxTemp, tempUnit),
                    style = MaterialTheme.typography.bodyLarge,
                    color = onColor,
                )
                Text(
                    formatTemperatureCompact(minTemp, tempUnit),
                    style = MaterialTheme.typography.bodyLarge,
                    color = mutedColor,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                WeatherIconBox(
                    icon = icon,
                    size = 38.dp,
                    tint = onColor,
                    contentDescription = conditionLabel,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "$precipitationProbability%",
                    color = accentColor,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    weekday,
                    color = onColor,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Suppress("TooGenericExceptionCaught")
@Composable
private fun dayLabel(dateStr: String?): String {
    if (dateStr == null) return "-"
    val date = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: return dateStr
    val locales = LocalConfiguration.current.locales
    val locale = if (!locales.isEmpty) locales[0] else java.util.Locale.getDefault()
    return try {
        val isoNum =
            when (date.dayOfWeek) {
                kotlinx.datetime.DayOfWeek.MONDAY -> 1
                kotlinx.datetime.DayOfWeek.TUESDAY -> 2
                kotlinx.datetime.DayOfWeek.WEDNESDAY -> 3
                kotlinx.datetime.DayOfWeek.THURSDAY -> 4
                kotlinx.datetime.DayOfWeek.FRIDAY -> 5
                kotlinx.datetime.DayOfWeek.SATURDAY -> 6
                kotlinx.datetime.DayOfWeek.SUNDAY -> 7
            }
        localizedDayOfWeekNames(DateNameStyle.SHORT, locale)[isoNum - 1]
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    } catch (e: Exception) {
        Log.dev("DailyCard", "Localized weekday fallback", e)
        localizedDayOfWeekNames(DateNameStyle.SHORT)[date.dayOfWeek.isoDayNumber - 1]
    }
}
