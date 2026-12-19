package com.vayunmathur.weather.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconGrass
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.wearPollenLevel

/** Pollen count card matching Pixel Weather's watch layout (3 circular progress rings: Grass, Tree, Weed). */
@Composable
fun WearPollenCard(
    grassPollen: Double?,
    treePollen: Double?,
    weedPollen: Double?,
    modifier: Modifier = Modifier,
) {
    WearInfoCard(
        title = stringResource(R.string.block_pollen),
        icon = {
            IconGrass(
                modifier = Modifier.size(18.dp),
                tint = WearWeatherPalette.Accent,
            )
        },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (grassPollen != null) {
                WearPollenRingItem(
                    label = stringResource(R.string.wear_pollen_grass),
                    grainsPerM3 = grassPollen,
                    modifier = Modifier.weight(1f),
                )
            }
            if (treePollen != null) {
                WearPollenRingItem(
                    label = stringResource(R.string.wear_pollen_tree),
                    grainsPerM3 = treePollen,
                    modifier = Modifier.weight(1f),
                )
            }
            if (weedPollen != null) {
                WearPollenRingItem(
                    label = stringResource(R.string.wear_pollen_weed),
                    grainsPerM3 = weedPollen,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun WearPollenRingItem(
    label: String,
    grainsPerM3: Double,
    modifier: Modifier = Modifier,
) {
    val level = wearPollenLevel(grainsPerM3)
    val ringColor = WearWeatherPalette.pollenRingColor(level)
    val progress = (level * 0.25f).coerceIn(0f, 1f)
    val severityRes =
        when (level) {
            0 -> R.string.none
            1 -> R.string.level_low
            2 -> R.string.medium
            3 -> R.string.level_high
            else -> R.string.level_severe
        }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(40.dp)) {
                val strokePx = 4.dp.toPx()
                val inset = strokePx / 2f + 1.dp.toPx()
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                val topLeft = Offset(inset, inset)
                val startAngle = 128f
                val totalSweep = 284f
                drawArc(
                    color = WearWeatherPalette.RingTrack,
                    startAngle = startAngle,
                    sweepAngle = totalSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                if (progress > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = startAngle,
                        sweepAngle = totalSweep * progress,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            }
            Text(
                text = level.toString(),
                color = ringColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            color = WearWeatherPalette.TextPrimary,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(severityRes),
            color = WearWeatherPalette.TextSecondary,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
