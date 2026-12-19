package com.vayunmathur.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.wearlink.weather.WearWeatherHour
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearCompactHourLabel
import com.vayunmathur.weather.domain.wearTemp

/**
 * Brief 4-hour forecast summary card matching Pixel Weather's watch home card:
 * header icon + "Hourly forecast", followed by 4 vertical columns of weather
 * glyph, temperature, and hour label (first hour highlighted). Tapping opens
 * the full tabbed forecast detail screen on the Hourly tab.
 */
@Composable
fun WearBriefHourlyCard(
    hourly: List<WearWeatherHour>,
    tempUnit: WearTemperatureUnit,
    is24Hour: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth(0.896f)
                .defaultMinSize(minHeight = 122.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(WearWeatherPalette.CardSurface)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconSchedule(
                modifier = Modifier.size(18.dp),
                tint = WearWeatherPalette.Accent,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.hourly_forecast),
                color = WearWeatherPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            hourly.take(4).forEachIndexed { index, hour ->
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics(mergeDescendants = true) {},
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    WearConditionIcon(
                        code = hour.weatherCode,
                        isDay = hour.isDay,
                        size = 22.dp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = wearTemp(hour.temperatureC, tempUnit),
                        color = WearWeatherPalette.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = wearCompactHourLabel(hour.timeIso, is24Hour = is24Hour),
                        color =
                            if (index == 0) {
                                WearWeatherPalette.Accent
                            } else {
                                WearWeatherPalette.TextSecondary
                            },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
    }
}
