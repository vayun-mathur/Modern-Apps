package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.watch.wear.R

private const val VOLUME_TRACK_ALPHA = 0.18f
private const val VOLUME_ARC_START_DEG = -30f
private const val VOLUME_ARC_SWEEP_DEG = 60f
private val VOLUME_ARC_STROKE = 4.dp
private val VOLUME_ARC_INSET = 4.dp

/**
 * Right-edge curved volume gauge mirroring stock Wear OS rotary volume
 * feedback, animating smoothly as volume changes and announcing updates
 * politely to TalkBack.
 */
@Composable
fun MediaControlsVolumeArc(
    volume: Int,
    maxVolume: Int,
) {
    if (maxVolume <= 0) return
    val clampedVolume = volume.coerceIn(0, maxVolume)
    val spokenVolume = stringResource(R.string.media_volume_cd, clampedVolume, maxVolume)
    val targetFraction = clampedVolume.toFloat() / maxVolume.toFloat()
    val volumeFraction = animatedFloat(targetFraction).coerceIn(0f, 1f)
    val trackColor = MaterialTheme.colors.onSurface.copy(alpha = VOLUME_TRACK_ALPHA)
    val activeColor = MaterialTheme.colors.primary

    Canvas(
        modifier =
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = spokenVolume
                    liveRegion = LiveRegionMode.Polite
                },
    ) {
        val strokePx = VOLUME_ARC_STROKE.toPx()
        val insetPx = VOLUME_ARC_INSET.toPx() + strokePx / 2f
        val arcSize = Size(size.width - insetPx * 2f, size.height - insetPx * 2f)
        if (arcSize.width > 0f && arcSize.height > 0f) {
            val topLeft = Offset(insetPx, insetPx)
            val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
            drawArc(
                color = trackColor,
                startAngle = VOLUME_ARC_START_DEG,
                sweepAngle = VOLUME_ARC_SWEEP_DEG,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke,
            )
            if (volumeFraction > 0f) {
                val activeSweep = VOLUME_ARC_SWEEP_DEG * volumeFraction
                drawArc(
                    color = activeColor,
                    startAngle = VOLUME_ARC_START_DEG + VOLUME_ARC_SWEEP_DEG - activeSweep,
                    sweepAngle = activeSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke,
                )
            }
        }
    }
}
