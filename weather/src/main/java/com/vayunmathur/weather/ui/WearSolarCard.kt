package com.vayunmathur.weather.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconClearNight
import com.vayunmathur.library.ui.IconSunny
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.WearSolarInfo
import com.vayunmathur.weather.domain.wearClockTimeLabel
import kotlin.math.cos
import kotlin.math.sin

/** Solar sunrise/sunset card matching Pixel Weather's watch layout (countdown + time + day/night arc). */
@Composable
fun WearSolarCard(
    solar: WearSolarInfo,
    is24Hour: Boolean,
    modifier: Modifier = Modifier,
) {
    val titleRes = if (solar.isSunset) R.string.sunset else R.string.sunrise
    val hours = solar.minutesUntilEvent / 60
    val minutes = solar.minutesUntilEvent % 60

    WearInfoCard(
        title = stringResource(titleRes),
        icon = {
            if (solar.isSunset) {
                IconClearNight(
                    modifier = Modifier.size(18.dp),
                    tint = WearWeatherPalette.SolarSunset,
                )
            } else {
                IconSunny(
                    modifier = Modifier.size(18.dp),
                    tint = WearWeatherPalette.SolarSunrise,
                )
            }
        },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (solar.minutesUntilEvent <= 0) {
                    Text(
                        text = stringResource(R.string.now),
                        color = WearWeatherPalette.TextPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.duration_h_m, hours, minutes),
                        color = WearWeatherPalette.TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = wearClockTimeLabel(solar.eventTimeIso, is24Hour = is24Hour),
                    color = WearWeatherPalette.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(6.dp))
            WearSolarRing(solar = solar)
        }
    }
}

@Composable
private fun WearSolarRing(
    solar: WearSolarInfo,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(36.dp)) {
        val strokePx = 4.5.dp.toPx()
        val inset = strokePx / 2f + 1.dp.toPx()
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        val topLeft = Offset(inset, inset)
        val radius = arcSize.width / 2f
        val cx = size.width / 2f
        val cy = size.height / 2f

        val dayFraction = solar.dayMinutes.toFloat() / (solar.dayMinutes + solar.nightMinutes).toFloat()
        val dayTotalDeg = dayFraction * 360f
        val nightTotalDeg = (1f - dayFraction) * 360f
        val gapDeg = 20f
        val daySweep = (dayTotalDeg - gapDeg * 2f).coerceAtLeast(16f)
        val nightSweep = (nightTotalDeg - gapDeg * 2f).coerceAtLeast(16f)

        rotate(degrees = nightTotalDeg / 2f + 90f, pivot = Offset(cx, cy)) {
            drawArc(
                color = WearWeatherPalette.SolarDayArc,
                startAngle = gapDeg,
                sweepAngle = daySweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            drawArc(
                color = WearWeatherPalette.SolarNightArc,
                startAngle = dayTotalDeg + gapDeg,
                sweepAngle = nightSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (solar.isSunset) {
                val sunAngleRad = Math.toRadians((gapDeg + solar.dayProgress * daySweep).toDouble())
                val sunCenter =
                    Offset(
                        x = cx + (radius * cos(sunAngleRad)).toFloat(),
                        y = cy + (radius * sin(sunAngleRad)).toFloat(),
                    )
                drawCircle(
                    color = WearWeatherPalette.CardSurface,
                    radius = 5.dp.toPx(),
                    center = sunCenter,
                )
                drawCircle(
                    color = Color.White,
                    radius = 3.5.dp.toPx(),
                    center = sunCenter,
                )
            }
        }
    }
}
