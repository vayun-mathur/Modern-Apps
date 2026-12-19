package com.vayunmathur.weather.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconRain
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.WearPrecipitationUnit
import com.vayunmathur.weather.domain.wearIsSnowCode
import com.vayunmathur.weather.domain.wearPrecipitationValue

/** Precipitation metric card matching Pixel Weather's watch layout (large total + unit + summary). */
@Composable
fun WearPrecipitationCard(
    precipitationMm: Double,
    weatherCode: Int,
    unit: WearPrecipitationUnit,
    modifier: Modifier = Modifier,
) {
    val (valueText, unitText) = wearPrecipitationValue(precipitationMm, unit)
    val subtitleRes =
        when {
            !precipitationMm.isFinite() || precipitationMm <= 0.0 -> R.string.wear_no_precipitation
            wearIsSnowCode(weatherCode) -> R.string.wear_total_snow
            else -> R.string.wear_total_rain
        }

    WearInfoCard(
        title = stringResource(R.string.metric_precipitation),
        icon = {
            IconRain(
                modifier = Modifier.size(18.dp),
                tint = WearWeatherPalette.Accent,
            )
        },
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = valueText,
                    color = WearWeatherPalette.TextPrimary,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = unitText,
                    color = WearWeatherPalette.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            Text(
                text = stringResource(subtitleRes),
                color = WearWeatherPalette.TextSecondary,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
