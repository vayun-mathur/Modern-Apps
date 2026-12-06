package com.vayunmathur.library.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Turns a horizontal swipe/fling on this content region into a sibling
 * route switch: leftward moves to the next sibling (+1), rightward to
 * the previous (-1), via [onNavigate]. This is the gesture half of the
 * swipe-between-routes pattern; the navigation half (replace, never
 * push, so Back still returns to the group's parent) is
 * `NavBackStack.navigateToSiblingOffset` in `:library`.
 *
 * Inner horizontal scrollers win: the detector only claims a gesture
 * once its accumulated movement is dominated by the X axis, and bails
 * for the whole gesture as soon as any change arrives already consumed
 * (a horizontal list, grid or pager inside the region got there first)
 * or the vertical axis wins past touch slop (the region's own vertical
 * list scrolls instead). Until it claims, it consumes nothing.
 *
 * Apply it to the content region only — never to a host scaffold as a
 * whole. Host chrome (top bar, sibling tab row, bottom navigation bar)
 * lives outside this modifier in [SwipeRouteHost]/`MainNavigation`, so
 * the bar is rendered once and stays still; only the content region
 * responds to the swipe and takes part in the route transition.
 *
 * A switch fires on release when the drag travelled at least 48dp, or
 * on a fling past 400dp/s in the drag direction, however far it got.
 */
@Composable
fun Modifier.swipeBetweenRoutes(onNavigate: (Int) -> Unit): Modifier {
    val latestOnNavigate by rememberUpdatedState(onNavigate)
    val density = LocalDensity.current
    val distanceThreshold = with(density) { 48.dp.toPx() }
    val velocityThreshold = with(density) { 400.dp.toPx() }
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var claimed = false
            var totalDx = 0f
            var totalDy = 0f
            var bailed = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (claimed && !bailed) {
                        val velocity = tracker.calculateVelocity().x
                        val byDistance = abs(totalDx) >= distanceThreshold
                        val byFling = abs(velocity) >= velocityThreshold &&
                            (velocity < 0f) == (totalDx < 0f)
                        if ((byDistance || byFling) && totalDx != 0f) {
                            latestOnNavigate(if (totalDx < 0f) 1 else -1)
                        }
                    }
                    break
                }
                // An inner horizontal scroller already claimed this one.
                if (change.isConsumed && !claimed) bailed = true
                tracker.addPosition(change.uptimeMillis, change.position)
                totalDx += change.position.x - change.previousPosition.x
                totalDy += change.position.y - change.previousPosition.y
                if (!claimed && !bailed) {
                    val pastSlop = abs(totalDx) > viewConfiguration.touchSlop ||
                        abs(totalDy) > viewConfiguration.touchSlop
                    when {
                        // Vertical wins: the region's list scrolls, not us.
                        pastSlop && abs(totalDy) >= abs(totalDx) -> bailed = true
                        // Clearly horizontal (bias, as in SwipeActionsBox).
                        abs(totalDx) > viewConfiguration.touchSlop &&
                            abs(totalDx) > 2f * abs(totalDy) -> claimed = true
                    }
                }
                if (claimed) change.consume()
            }
        }
    }
}
