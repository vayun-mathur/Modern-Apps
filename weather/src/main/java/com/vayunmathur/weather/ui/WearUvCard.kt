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
import com.vayunmathur.library.ui.IconSunny
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.wearUvCategoryIndex
import kotlin.math.roundToInt

/** UV index metric card matching Pixel Weather's watch layout (value + warning + 5-stop sweep gauge). */
@Composable
fun WearUvCard(
    uvIndex: Double,
    modifier: Modifier = Modifier,
) {
    val uvInt = uvIndex.roundToInt().coerceAtLeast(0)
    val categoryIdx = wearUvCategoryIndex(uvIndex)
    val labelRes =
        when (categoryIdx) {
            0 -> R.string.level_low
            1 -> R.string.level_moderate
            2 -> R.string.level_high
            3 -> R.string.level_very_high
            else -> R.string.level_extreme
        }
    val progress = (uvInt / 11f).coerceIn(0f, 1f)

    WearInfoCard(
        title = stringResource(R.string.metric_uv_index),
        icon = {
            IconSunny(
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = uvInt.toString(),
                        color = WearWeatherPalette.TextPrimary,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    if (uvInt >= 3) {
                        Spacer(Modifier.width(4.dp))
                        IconWarning(
                            modifier = Modifier.size(20.dp),
                            tint = WearWeatherPalette.SunIcon,
                        )
                    }
                }
                Text(
                    text = stringResource(labelRes),
                    color = WearWeatherPalette.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            WearGradientArcGauge(
                progress = progress,
                colorStops = WearWeatherPalette.UvRingStops,
            )
        }
    }
}
