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
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearShortWeekday
import com.vayunmathur.weather.domain.wearTemp

/**
 * Brief 4-day forecast summary card matching Pixel Weather's watch home card:
 * header icon + "Day forecast", followed by 4 vertical columns of weather
 * glyph, high temp, low temp, and short weekday (today highlighted). Tapping
 * opens the full tabbed forecast detail screen on the Daily tab.
 */
@Composable
fun WearBriefDailyCard(
    daily: List<WearWeatherDay>,
    tempUnit: WearTemperatureUnit,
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
            IconCalendar(
                modifier = Modifier.size(18.dp),
                tint = WearWeatherPalette.Accent,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.wear_day_forecast),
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
            daily.take(4).forEachIndexed { index, day ->
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics(mergeDescendants = true) {},
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    WearConditionIcon(
                        code = day.weatherCode,
                        isDay = true,
                        size = 22.dp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = wearTemp(day.temperatureMaxC, tempUnit),
                        color = WearWeatherPalette.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        text = wearTemp(day.temperatureMinC, tempUnit),
                        color = WearWeatherPalette.TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = wearShortWeekday(day.dateIso),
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
