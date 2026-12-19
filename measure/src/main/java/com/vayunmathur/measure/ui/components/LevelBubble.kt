package com.vayunmathur.measure.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.measure.R
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.platform.LevelUiState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Deflection at which the bubble reaches the edge of its travel. */
private const val MAX_DISPLAY_DEG = 15.0

/** Tolerance in degrees within which a surface or edge is considered level. */
internal const val LEVEL_TOLERANCE_DEG = 0.35

/** Renders either the two-axis flat surface bubble or the single-axis edge bubble for [state]. */
@Composable
fun LevelBubble(
    state: LevelUiState,
    modifier: Modifier = Modifier,
) {
    if (state.isFlat) {
        val description =
            stringResource(
                R.string.level_surface_bubble_description,
                Units.formatAngle(state.pitchDeg),
                Units.formatAngle(state.rollDeg),
            )
        SurfaceBubble(
            pitchDeg = state.pitchDeg,
            rollDeg = state.rollDeg,
            description = description,
            modifier = modifier,
        )
    } else {
        val description =
            stringResource(
                R.string.level_edge_bubble_description,
                Units.formatAngle(state.edgeAngleDeg),
            )
        EdgeBubble(
            angleDeg = state.edgeAngleDeg,
            uiRotationDeg = state.uiRotationDeg,
            description = description,
            modifier = modifier,
        )
    }
}

@Composable
private fun SurfaceBubble(
    pitchDeg: Double,
    rollDeg: Double,
    description: String,
    modifier: Modifier = Modifier,
) {
    val outline = MaterialTheme.colorScheme.outline
    val primary = MaterialTheme.colorScheme.primary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val level = abs(pitchDeg) < LEVEL_TOLERANCE_DEG && abs(rollDeg) < LEVEL_TOLERANCE_DEG

    Canvas(modifier.semantics { contentDescription = description }) {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(surfaceVariant, radius, center)
        drawCircle(outline, radius, center, style = Stroke(2f))
        val bubbleRadius = min(radius * 0.18f, 44f)
        drawCircle(outline, bubbleRadius * 1.35f, center, style = Stroke(2f))
        drawLine(outline, Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1f)
        drawLine(outline, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1f)

        val (offsetX, offsetY) = surfaceBubbleNormalizedOffset(pitchDeg, rollDeg)
        val travel = radius - bubbleRadius
        val pos = Offset(center.x + offsetX * travel, center.y + offsetY * travel)

        drawCircle(
            color = if (level) primary else primary.copy(alpha = 0.6f),
            radius = bubbleRadius,
            center = pos,
        )
    }
}

@Composable
private fun EdgeBubble(
    angleDeg: Double,
    uiRotationDeg: Float,
    description: String,
    modifier: Modifier = Modifier,
) {
    val outline = MaterialTheme.colorScheme.outline
    val primary = MaterialTheme.colorScheme.primary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val level = abs(angleDeg) < LEVEL_TOLERANCE_DEG

    Canvas(
        modifier
            .semantics { contentDescription = description }
            .rotate(uiRotationDeg),
    ) {
        val barHeight = min(size.height, 90f.coerceAtLeast(size.height * 0.4f))
        val top = (size.height - barHeight) / 2f
        val w = size.width

        drawRoundRect(
            color = surfaceVariant,
            topLeft = Offset(0f, top),
            size = Size(w, barHeight),
            cornerRadius = CornerRadius(barHeight / 2f),
        )
        drawLine(outline, Offset(w / 2f, top), Offset(w / 2f, top + barHeight), 2f)

        val bubbleRadius = barHeight * 0.35f
        drawCircle(
            outline,
            bubbleRadius * 1.3f,
            Offset(w / 2f, top + barHeight / 2f),
            style = Stroke(2f),
        )

        val n = edgeBubbleNormalizedOffset(angleDeg)
        val cx = w / 2f + n * (w / 2f - bubbleRadius)
        drawCircle(
            color = if (level) primary else primary.copy(alpha = 0.6f),
            radius = bubbleRadius,
            center = Offset(cx, top + barHeight / 2f),
        )
    }
}

/**
 * Normalised `(dx, dy)` canvas offset in `[-1, 1]` for the flat 2D bubble.
 * Canvas `+x` is screen right and `+y` is screen down, so positive roll (right edge higher)
 * moves `+x` and positive pitch (top edge higher) moves `-y`.
 */
internal fun surfaceBubbleNormalizedOffset(
    pitchDeg: Double,
    rollDeg: Double,
): Pair<Float, Float> {
    val nx = (rollDeg / MAX_DISPLAY_DEG).coerceIn(-1.0, 1.0).toFloat()
    val ny = (-pitchDeg / MAX_DISPLAY_DEG).coerceIn(-1.0, 1.0).toFloat()
    val norm = hypot(nx, ny)
    if (norm <= 0f) return 0f to 0f
    val mag = norm.coerceAtMost(1f)
    return (nx / norm * mag) to (ny / norm * mag)
}

/**
 * Normalised `dx` canvas offset in `[-1, 1]` along the horizontal bar (before `uiRotationDeg`).
 * Positive [angleDeg] means the bar's right end is higher, so the bubble moves toward `+x`.
 */
internal fun edgeBubbleNormalizedOffset(angleDeg: Double): Float =
    (angleDeg / MAX_DISPLAY_DEG).coerceIn(-1.0, 1.0).toFloat()
