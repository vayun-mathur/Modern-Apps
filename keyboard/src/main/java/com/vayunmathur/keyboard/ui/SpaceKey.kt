package com.vayunmathur.keyboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.keyboard.R
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Horizontal drag distance on the space bar that moves the cursor by one character. */
internal val SpaceCursorStep = 24.dp

/**
 * Whole cursor steps in a horizontal drag of [dragPx] at [stepPx] per step.
 * Truncates toward zero, so a drag short of one step is still a tap, and a
 * leftward drag gives negative (backwards) steps.
 */
internal fun spaceCursorSteps(dragPx: Float, stepPx: Float): Int =
    if (stepPx <= 0f) 0 else (dragPx / stepPx).toInt()

/**
 * Space bar: tap inserts a space; a horizontal drag slides the text cursor by
 * one character per [SpaceCursorStep] of drag instead, inserting nothing
 * (#555). [label] names the active layout, which is how the user can tell at
 * a glance which language they are typing.
 */
@Composable
fun RowScope.SpaceKey(
    height: Dp,
    weight: Float,
    label: String,
    onSpace: () -> Unit,
    onSpaceCursorMove: (Int) -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tick = rememberKeyHapticTick()
    val currentTick by rememberUpdatedState(tick)
    val currentOnSpace by rememberUpdatedState(onSpace)
    val currentOnCursorMove by rememberUpdatedState(onSpaceCursorMove)
    val density = LocalDensity.current
    val stepPx = with(density) { SpaceCursorStep.toPx() }
    val currentStepPx by rememberUpdatedState(stepPx)
    val spaceLabel = stringResource(R.string.key_space)
    Box(
        modifier =
            Modifier
                .weight(weight)
                .height(height + KeyPadding * 2)
                .semantics(mergeDescendants = true) {
                    contentDescription = spaceLabel
                    role = Role.Button
                    onClick(label = spaceLabel) {
                        currentTick()
                        currentOnSpace()
                        true
                    }
                }
                // One gesture, like CharKey: a tap is a space, but as soon as the
                // drag earns a cursor step the press belongs to the cursor and the
                // release must not also type the space it started as. Keyed on Unit
                // for the same reason CharKey is — restarting mid-press strands the
                // Press interaction (see CharKey).
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val press = PressInteraction.Press(down.position)
                        try {
                            interaction.tryEmit(press)
                            var emittedSteps = 0
                            var upPositionX = down.position.x
                            var released = false
                            while (!released) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null) {
                                    if (event.changes.any { it.pressed && !it.previousPressed }) {
                                        return@awaitEachGesture
                                    }
                                    continue
                                }
                                upPositionX = change.position.x
                                val steps = spaceCursorSteps(
                                    change.position.x - down.position.x,
                                    currentStepPx,
                                )
                                if (steps != emittedSteps) {
                                    currentOnCursorMove(steps - emittedSteps)
                                    emittedSteps = steps
                                }
                                if (!change.pressed) released = true
                            }
                            if (emittedSteps == 0 &&
                                spaceCursorSteps(upPositionX - down.position.x, currentStepPx) == 0
                            ) {
                                currentTick()
                                currentOnSpace()
                            }
                        } finally {
                            interaction.tryEmit(PressInteraction.Release(press))
                        }
                    }
                }
                .padding(KeyPadding)
                .clip(KeyShape)
                .background(if (pressed) pressedKeyColor() else charKeyColor()),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
