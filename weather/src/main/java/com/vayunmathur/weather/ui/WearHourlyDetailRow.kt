package com.vayunmathur.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import com.vayunmathur.library.ui.IconRain
import com.vayunmathur.library.wearlink.weather.WearWeatherHour
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearHourLabel
import com.vayunmathur.weather.domain.wearTemp

/** Grouped 52 dp hourly forecast row matching Pixel Weather's watch hourly detail screen. */
@Composable
fun WearHourlyDetailRow(
    hour: WearWeatherHour,
    tempUnit: WearTemperatureUnit,
    is24Hour: Boolean,
    isLast: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape =
        if (isLast) {
            RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
        } else {
            RoundedCornerShape(8.dp)
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth(0.896f)
                .height(52.dp)
                .clip(shape)
                .background(WearWeatherPalette.CardSurface)
                .padding(horizontal = 14.dp)
                .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WearConditionIcon(code = hour.weatherCode, isDay = hour.isDay, size = 24.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = wearHourLabel(hour.timeIso, is24Hour = is24Hour),
            color = WearWeatherPalette.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = wearTemp(hour.temperatureC, tempUnit),
                color = WearWeatherPalette.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (hour.precipitationProbabilityPercent >= 5) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${hour.precipitationProbabilityPercent}%",
                        color = WearWeatherPalette.PrecipitationBlue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(2.dp))
                    IconRain(
                        modifier = Modifier.size(12.dp),
                        tint = WearWeatherPalette.PrecipitationBlue,
                    )
                }
            }
        }
    }
}

/** Highlighted "Now" lead card at the top of the hourly forecast tab. */
@Composable
internal fun WearNowHourlyHeroRow(
    hour: WearWeatherHour,
    tempUnit: WearTemperatureUnit,
    isLargeWatch: Boolean,
    isOnly: Boolean,
) {
    val shape =
        if (isOnly) {
            RoundedCornerShape(24.dp)
        } else {
            RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 8.dp, bottomEnd = 8.dp)
        }
    val heroTempSize = if (isLargeWatch) 28.sp else 24.sp
    Column(
        modifier =
            Modifier
                .fillMaxWidth(0.896f)
                .clip(shape)
                .background(WearWeatherPalette.HighlightSurface)
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .semantics(mergeDescendants = true) {},
    ) {
        Text(
            text = stringResource(R.string.now),
            color = WearWeatherPalette.Accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = wearTemp(hour.temperatureC, tempUnit),
                color = WearWeatherPalette.TextPrimary,
                fontSize = heroTempSize,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (hour.precipitationProbabilityPercent >= 5) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${hour.precipitationProbabilityPercent}%",
                    color = WearWeatherPalette.PrecipitationBlue,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            WearConditionIcon(code = hour.weatherCode, isDay = hour.isDay, size = 32.dp)
        }
    }
}
