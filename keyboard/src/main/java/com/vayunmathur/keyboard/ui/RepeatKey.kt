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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.vayunmathur.library.ui.LocalContentColor
import com.vayunmathur.library.ui.MaterialTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** How long backspace must be held still before repeat delete starts. */
internal const val BACKSPACE_REPEAT_DELAY_MS = 350L

/** Interval between repeat deletes once repeat delete has started. */
internal const val BACKSPACE_REPEAT_INTERVAL_MS = 45L

/**
 * True when a press has travelled far enough horizontally — and more
 * horizontally than vertically — to be a backspace swipe rather than a tap
 * or a hold. Vertical travel alone never selects.
 */
internal fun isBackspaceSwipe(dxPx: Float, dyPx: Float, touchSlopPx: Float): Boolean =
    abs(dxPx) > touchSlopPx && abs(dxPx) > abs(dyPx)

/**
 * Backspace: a tap deletes one character, holding still repeats the delete,
 * and swiping horizontally selects text for deletion on release (#677).
 *
 * Nothing is deleted on press. The first delete waits until the gesture has
 * classified itself — release before the touch slop is the tap, holding
 * still past [BACKSPACE_REPEAT_DELAY_MS] starts the repeat, and horizontal
 * travel past the touch slop before either of those is the swipe — so a
 * swipe's selection anchor is always the untouched cursor position where
 * the gesture started, never a position repaired after a delete already
 * landed. Once the repeat has started, travel no longer reclassifies the
 * gesture: by then a delete may have fired, and there would be no honest
 * anchor left to select from.
 */
@Composable
fun RowScope.RepeatKey(
    height: Dp,
    weight: Float,
    onRepeat: () -> Unit,
    onSwipeSelect: (Int) -> Unit = {},
    onSwipeDelete: () -> Unit = {},
    onSwipeCancel: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scope = rememberCoroutineScope()
    // Captured for the pointerInput block below, which can't read CompositionLocals itself.
    val currentTick by rememberUpdatedState(rememberKeyHapticTick())
    val currentOnRepeat by rememberUpdatedState(onRepeat)
    val currentOnSwipeSelect by rememberUpdatedState(onSwipeSelect)
    val currentOnSwipeDelete by rememberUpdatedState(onSwipeDelete)
    val currentOnSwipeCancel by rememberUpdatedState(onSwipeCancel)
    val density = LocalDensity.current
    val stepPx = with(density) { SpaceCursorStep.toPx() }
    val currentStepPx by rememberUpdatedState(stepPx)
    Box(
        modifier =
            Modifier
                .weight(weight)
                .height(height + KeyPadding * 2)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick {
                        currentTick()
                        currentOnRepeat()
                        true
                    }
                }.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val press = PressInteraction.Press(down.position)
                        // How this press ends, decided by whichever of release,
                        // the repeat delay, or horizontal travel comes first.
                        var selecting = false
                        var repeating = false
                        var settled = false
                        var emittedSteps = 0
                        val repeatJob =
                            scope.launch {
                                delay(BACKSPACE_REPEAT_DELAY_MS)
                                if (selecting || settled) return@launch
                                repeating = true
                                while (true) {
                                    currentOnRepeat()
                                    delay(BACKSPACE_REPEAT_INTERVAL_MS)
                                }
                            }
                        try {
                            interaction.tryEmit(press)
                            // Once per press, not per repeat: holding backspace buzzes once, then
                            // deletes silently the way Gboard does.
                            currentTick()
                            var released = false
                            while (!released) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null) {
                                    if (event.changes.any { it.pressed && !it.previousPressed }) {
                                        // Our own up was lost; abandon rather than
                                        // hang on a gesture that is already over.
                                        if (selecting) currentOnSwipeCancel()
                                        settled = true
                                        return@awaitEachGesture
                                    }
                                    continue
                                }
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (!selecting && !repeating &&
                                    isBackspaceSwipe(dx, dy, viewConfiguration.touchSlop)
                                ) {
                                    selecting = true
                                    repeatJob.cancel()
                                    emittedSteps = spaceCursorSteps(dx, currentStepPx)
                                    currentOnSwipeSelect(emittedSteps)
                                } else if (selecting) {
                                    val steps = spaceCursorSteps(dx, currentStepPx)
                                    if (steps != emittedSteps) {
                                        emittedSteps = steps
                                        currentOnSwipeSelect(steps)
                                    }
                                }
                                if (!change.pressed) {
                                    released = true
                                    settled = true
                                    when {
                                        // Back at the anchor the selection is empty:
                                        // the swipe cancels and deletes nothing.
                                        selecting && emittedSteps == 0 -> currentOnSwipeCancel()
                                        selecting -> currentOnSwipeDelete()
                                        repeating -> Unit
                                        // A release that never classified is the tap.
                                        else -> currentOnRepeat()
                                    }
                                }
                            }
                        } finally {
                            repeatJob.cancel()
                            // A selection whose gesture died without a release
                            // collapses back to its anchor instead of deleting.
                            if (selecting && !settled) currentOnSwipeCancel()
                            interaction.tryEmit(PressInteraction.Release(press))
                        }
                    }
                }.padding(KeyPadding)
                .clip(KeyShape)
                .background(if (pressed) pressedKeyColor() else specialKeyColor()),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) { content() }
    }
}
