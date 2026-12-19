package com.vayunmathur.weather.ui

import androidx.compose.foundation.layout.Arrangement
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
import com.vayunmathur.library.ui.IconWind
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.wearAqiCategoryIndex

/** AQI metric card matching Pixel Weather's watch layout (value + label + 6-color sweep gauge). */
@Composable
fun WearAqiCard(
    usAqi: Int,
    modifier: Modifier = Modifier,
) {
    val categoryIdx = wearAqiCategoryIndex(usAqi)
    val labelRes =
        when (categoryIdx) {
            0 -> R.string.aqi_good
            1 -> R.string.level_moderate
            2 -> R.string.aqi_unhealthy_sensitive
            3 -> R.string.aqi_unhealthy
            4 -> R.string.aqi_very_unhealthy
            else -> R.string.aqi_hazardous
        }
    val colors = WearWeatherPalette.AqiRingColors
    val stops =
        colors.mapIndexed { idx, c -> (idx.toFloat() / colors.size.toFloat()) to c } +
            (1.0f to colors.last())
    val progress = (categoryIdx + 0.5f) / colors.size.toFloat()

    WearInfoCard(
        title = stringResource(R.string.wear_aqi),
        icon = {
            IconWind(
                modifier = Modifier.size(18.dp),
                tint = WearWeatherPalette.Accent,
            )
        },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = usAqi.toString(),
                    color = WearWeatherPalette.TextPrimary,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(labelRes),
                    color = WearWeatherPalette.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            WearGradientArcGauge(
                progress = progress,
                colorStops = stops,
            )
        }
    }
}
