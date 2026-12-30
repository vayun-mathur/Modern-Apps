package com.vayunmathur.recorder.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.recorder.domain.DEFAULT_WAVEFORM_BARS
import com.vayunmathur.recorder.domain.MAX_WAVEFORM_LEVEL
import com.vayunmathur.recorder.domain.MIN_WAVEFORM_LEVEL

/** Semantic test tag attached to [RecordingWaveform] for Compose UI tests. */
const val RECORDING_WAVEFORM_TAG = "recording_waveform"

/**
 * Live scrolling symmetrical rounded-bar audio waveform inspired by Material 3 / Pixel Recorder:
 * newest samples enter at the active right leading edge highlighted in recording red and scroll
 * smoothly leftward across a soft color gradient over a subtle horizontal center baseline.
 */
@Composable
fun RecordingWaveform(
    levels: List<Float>,
    modifier: Modifier = Modifier,
    maxBars: Int = DEFAULT_WAVEFORM_BARS,
) {
    val baselineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = BASELINE_ALPHA)
    val idleBarColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = IDLE_BAR_ALPHA)
    val olderBarColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = OLDER_BAR_ALPHA)
    val activeAccentColor = MaterialTheme.colorScheme.primary
    val leadingBarColor = RecordButtonColor

    Canvas(modifier = modifier.testTag(RECORDING_WAVEFORM_TAG)) {
        val slotCount = maxBars.coerceAtLeast(1)
        if (size.width <= 0f || size.height <= 0f) return@Canvas

        val centerY = size.height / 2f
        val baselineStroke = 1.dp.toPx()
        drawLine(
            color = baselineColor,
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = baselineStroke,
            cap = StrokeCap.Round,
        )

        val stepX = size.width / slotCount
        val barWidth = (stepX * BAR_WIDTH_FRACTION).coerceIn(MIN_BAR_WIDTH.toPx(), MAX_BAR_WIDTH.toPx())
        val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val verticalInset = VERTICAL_INSET.toPx()
        val maxBarHeight = (size.height - verticalInset * 2f).coerceAtLeast(barWidth)
        val minBarHeight = (maxBarHeight * MIN_WAVEFORM_LEVEL).coerceAtLeast(barWidth)

        val visible = if (levels.size > slotCount) levels.takeLast(slotCount) else levels
        val firstActiveSlot = slotCount - visible.size

        // Subtle idle floor across unfilled leading slots before the window fills.
        for (slot in 0 until firstActiveSlot) {
            val left = slot * stepX + (stepX - barWidth) / 2f
            drawRoundRect(
                color = idleBarColor,
                topLeft = Offset(left, centerY - minBarHeight / 2f),
                size = Size(barWidth, minBarHeight),
                cornerRadius = cornerRadius,
            )
        }

        // Active captured bars aligned to the right edge with a recency color gradient.
        val denom = (visible.size - 1).coerceAtLeast(1).toFloat()
        for (i in visible.indices) {
            val slot = firstActiveSlot + i
            val recency = if (visible.size == 1) 1f else i.toFloat() / denom
            val barColor =
                barColorForRecency(
                    recency = recency,
                    olderColor = olderBarColor,
                    accentColor = activeAccentColor,
                    leadingColor = leadingBarColor,
                )
            val level = visible[i].coerceIn(MIN_WAVEFORM_LEVEL, MAX_WAVEFORM_LEVEL)
            val barHeight = (level * maxBarHeight).coerceAtLeast(minBarHeight)
            val left = slot * stepX + (stepX - barWidth) / 2f
            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, centerY - barHeight / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = cornerRadius,
            )
        }

        // Subtle live playhead accent along the newest active right edge.
        val playheadX = (size.width - PLAYHEAD_STROKE.toPx() / 2f).coerceAtLeast(0f)
        drawLine(
            color = leadingBarColor.copy(alpha = PLAYHEAD_ALPHA),
            start = Offset(playheadX, verticalInset),
            end = Offset(playheadX, size.height - verticalInset),
            strokeWidth = PLAYHEAD_STROKE.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

private fun barColorForRecency(
    recency: Float,
    olderColor: Color,
    accentColor: Color,
    leadingColor: Color,
): Color =
    if (recency < LEADING_EDGE_START) {
        val t = (recency / LEADING_EDGE_START).coerceIn(0f, 1f)
        lerp(olderColor, accentColor.copy(alpha = ACCENT_BAR_ALPHA), t)
    } else {
        val t = ((recency - LEADING_EDGE_START) / (1f - LEADING_EDGE_START)).coerceIn(0f, 1f)
        lerp(accentColor.copy(alpha = ACCENT_BAR_ALPHA), leadingColor, t)
    }

private const val BASELINE_ALPHA = 0.16f
private const val IDLE_BAR_ALPHA = 0.20f
private const val OLDER_BAR_ALPHA = 0.42f
private const val ACCENT_BAR_ALPHA = 0.85f
private const val PLAYHEAD_ALPHA = 0.48f
private const val BAR_WIDTH_FRACTION = 0.56f
private const val LEADING_EDGE_START = 0.78f
private val MIN_BAR_WIDTH = 2.dp
private val MAX_BAR_WIDTH = 6.dp
private val VERTICAL_INSET = 8.dp
private val PLAYHEAD_STROKE = 1.5.dp
