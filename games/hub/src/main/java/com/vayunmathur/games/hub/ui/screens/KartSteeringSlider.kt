package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import kotlin.math.abs

private const val TILT_DEADZONE = 0.08f
private const val TILT_FULL_ACCEL = 5.5f

/** Pure tilt-to-steering helper (JVM-testable; returns normalized `-1..1` with deadzone). */
internal fun tiltToSteer(
    accelX: Float,
    accelY: Float,
    isLandscape: Boolean,
): Float {
    val rawAxis = if (isLandscape) accelY else -accelX
    if (!rawAxis.isFinite()) return 0f
    val normalized = (rawAxis / TILT_FULL_ACCEL).coerceIn(-1f, 1f)
    return if (abs(normalized) < TILT_DEADZONE) 0f else normalized
}

/**
 * Horizontal analog steering slider/wheel for the inputs-only Kart TV phone controller.
 * Releases smoothly back to center; displays live tilt deflection when [externalValue] is set.
 */
@Composable
internal fun KartSteeringSlider(
    externalValue: Float?,
    onSteer: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragValue by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val shown = if (dragging) dragValue else (externalValue ?: dragValue)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val thumbColor = MaterialTheme.colorScheme.primary
    val centerMark = MaterialTheme.colorScheme.outline
    val label = stringResource(R.string.pad_steer_wheel)
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(16.dp))
                .semantics { contentDescription = label },
    ) {
        Canvas(
            modifier =
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                dragging = true
                                val norm = ((pos.x / size.width.coerceAtLeast(1)) * 2f - 1f).coerceIn(-1f, 1f)
                                dragValue = norm
                                onSteer(norm)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val norm =
                                    ((change.position.x / size.width.coerceAtLeast(1)) * 2f - 1f).coerceIn(-1f, 1f)
                                dragValue = norm
                                onSteer(norm)
                            },
                            onDragEnd = {
                                dragging = false
                                dragValue = 0f
                                onSteer(0f)
                            },
                            onDragCancel = {
                                dragging = false
                                dragValue = 0f
                                onSteer(0f)
                            },
                        )
                    },
        ) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(16.dp.toPx()))
            val midX = size.width * 0.5f
            drawLine(centerMark, Offset(midX, 12.dp.toPx()), Offset(midX, size.height - 12.dp.toPx()), 2.dp.toPx())
            val thumbW = 48.dp.toPx()
            val travel = (size.width - thumbW) * 0.5f
            val thumbX = midX + shown * travel - thumbW * 0.5f
            drawRoundRect(
                color = thumbColor.copy(alpha = if (dragging) 0.95f else 0.78f),
                topLeft = Offset(thumbX, 10.dp.toPx()),
                size = Size(thumbW, size.height - 20.dp.toPx()),
                cornerRadius = CornerRadius(12.dp.toPx()),
            )
        }
    }
}

@Composable
internal fun DeckHoldButton(
    label: String,
    minHeight: Dp,
    onHeld: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.surfaceVariant,
    accentContent: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    var pressed by remember { mutableStateOf(false) }
    val currentOnHeld by rememberUpdatedState(onHeld)
    Box(
        modifier =
            modifier
                .heightIn(min = minHeight)
                .clip(RoundedCornerShape(14.dp))
                .background(if (pressed) MaterialTheme.colorScheme.primary else accent)
                .semantics { role = Role.Button }
                .pointerInput(label) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            currentOnHeld(true)
                            try {
                                tryAwaitRelease()
                            } finally {
                                pressed = false
                                currentOnHeld(false)
                            }
                        },
                    )
                }.padding(horizontal = Spacing.md, vertical = Spacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (pressed) MaterialTheme.colorScheme.onPrimary else accentContent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun toggleBit(
    bits: Long,
    bit: Long,
    held: Boolean,
): Long = if (held) bits or bit else bits and bit.inv()
