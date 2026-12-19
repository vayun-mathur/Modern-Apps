package com.vayunmathur.weather.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared dark metric card shell matching Pixel Weather's watch info cards:
 * 89.6% width, 26 dp corner radius, icon + title header row, 8 dp gap to body.
 */
@Composable
fun WearInfoCard(
    title: String,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth(0.896f)
                .clip(RoundedCornerShape(26.dp))
                .background(WearWeatherPalette.CardSurface)
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            Spacer(Modifier.width(4.dp))
            Text(
                text = title,
                color = WearWeatherPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

/**
 * 36 dp circular gradient gauge with a 63-degree bottom gap and a high-contrast
 * white thumb marker positioned at [progress] (0f..1f), matching Pixel Weather's
 * UV and AQI card rings.
 */
@Composable
internal fun WearGradientArcGauge(
    progress: Float,
    colorStops: List<Pair<Float, Color>>,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Canvas(modifier = modifier.size(36.dp)) {
        val strokePx = 4.5.dp.toPx()
        val inset = strokePx / 2f + 1.dp.toPx()
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        val topLeft = Offset(inset, inset)
        val radius = arcSize.width / 2f
        val cx = size.width / 2f
        val cy = size.height / 2f

        val startAngle = 14.3f
        val sweepAngle = 297.4f
        // Rotate by 107 deg so the ~63 deg gap sits cleanly at bottom-center.
        rotate(degrees = 107f, pivot = Offset(cx, cy)) {
            val scaledStops =
                colorStops.map { (stop, color) ->
                    ((startAngle + stop * sweepAngle) / 360f).coerceIn(0f, 1f) to color
                }.toTypedArray()
            drawArc(
                brush = Brush.sweepGradient(colorStops = scaledStops, center = Offset(cx, cy)),
                startAngle = startAngle,
                sweepAngle = sweepAngle,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )

            val angleRad = Math.toRadians((startAngle + clamped * sweepAngle).toDouble())
            val thumbCenter =
                Offset(
                    x = cx + (radius * cos(angleRad)).toFloat(),
                    y = cy + (radius * sin(angleRad)).toFloat(),
                )
            drawCircle(
                color = WearWeatherPalette.CardSurface,
                radius = 4.8.dp.toPx(),
                center = thumbCenter,
            )
            drawCircle(
                color = Color.White,
                radius = 3.2.dp.toPx(),
                center = thumbCenter,
            )
        }
    }
}
