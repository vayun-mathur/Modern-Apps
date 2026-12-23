package com.vayunmathur.youpipe.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.domain.VideoSheetDragMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Interactive drag + spring-settle state for collapsing [VideoPage] continuously into the docked
 * bottom mini-player bar.
 */
@Stable
class VideoSheetDragState internal constructor(
    private val scope: CoroutineScope,
    private val onCollapsed: () -> Unit,
) {
    private val offset = Animatable(0f)
    private var pendingOffsetPx = 0f

    var collapseDistancePx by mutableFloatStateOf(0f)
        private set

    var isDragging by mutableStateOf(false)
        private set

    var isCollapsing by mutableStateOf(false)
        private set

    /** Live vertical sheet translation in pixels (`0f..collapseDistancePx`). */
    val dragOffsetPx: Float
        get() = offset.value

    /** Live normalized collapse fraction in `[0f, 1f]`. */
    val progress: Float
        get() = VideoSheetDragMath.dragProgress(offset.value, collapseDistancePx)

    fun updateCollapseDistance(distancePx: Float) {
        val safe = distancePx.coerceAtLeast(0f)
        collapseDistancePx = safe
        if (safe > 0f) {
            offset.updateBounds(0f, safe)
        }
        if (!isDragging && !isCollapsing && offset.value > safe) {
            pendingOffsetPx = safe
            scope.launch { offset.snapTo(safe) }
        }
    }

    fun onDragStart() {
        if (isCollapsing) return
        isDragging = true
        pendingOffsetPx = offset.value
        scope.launch { offset.stop() }
    }

    fun onDragDelta(deltaPx: Float) {
        if (isCollapsing || collapseDistancePx <= 0f) return
        val next = VideoSheetDragMath.clampDragOffset(pendingOffsetPx + deltaPx, collapseDistancePx)
        pendingOffsetPx = next
        scope.launch { offset.snapTo(next) }
    }

    fun onDragEnd(velocityPxPerSec: Float) {
        if (isCollapsing) return
        isDragging = false
        if (collapseDistancePx <= 0f) return
        val currentOffset = pendingOffsetPx
        val currentProgress = VideoSheetDragMath.dragProgress(currentOffset, collapseDistancePx)
        val collapse = VideoSheetDragMath.shouldCollapseOnRelease(currentProgress, velocityPxPerSec)
        val settleSpec = spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        )
        if (collapse) {
            isCollapsing = true
            val target = collapseDistancePx
            pendingOffsetPx = target
            scope.launch {
                offset.animateTo(
                    targetValue = target,
                    initialVelocity = velocityPxPerSec.coerceAtLeast(0f),
                    animationSpec = settleSpec,
                )
                onCollapsed()
            }
        } else {
            pendingOffsetPx = 0f
            scope.launch {
                offset.animateTo(
                    targetValue = 0f,
                    initialVelocity = velocityPxPerSec,
                    animationSpec = settleSpec,
                )
            }
        }
    }

    fun reset() {
        isDragging = false
        isCollapsing = false
        pendingOffsetPx = 0f
        scope.launch { offset.snapTo(0f) }
    }
}

@Composable
internal fun rememberVideoSheetDragState(onCollapsed: () -> Unit): VideoSheetDragState {
    val scope = rememberCoroutineScope()
    val latestOnCollapsed by rememberUpdatedState(onCollapsed)
    return remember(scope) {
        VideoSheetDragState(scope = scope, onCollapsed = { latestOnCollapsed() })
    }
}

/**
 * Vertical drag gesture on the video surface: in fullscreen mode a downward swipe or fling exits
 * fullscreen; in normal mode it drives [VideoSheetDragState] continuously frame by frame.
 */
internal fun Modifier.videoSheetDragGesture(
    enabled: Boolean,
    discreteSwipeOnly: Boolean,
    onDiscreteSwipeDown: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
): Modifier =
    pointerInput(enabled, discreteSwipeOnly, onDiscreteSwipeDown, onDragStart, onDragDelta, onDragEnd) {
        if (!enabled) return@pointerInput
        val discreteThresholdPx = FULLSCREEN_SWIPE_THRESHOLD_DP.dp.toPx()
        val velocityTracker = VelocityTracker()
        var cumulativeDragY = 0f
        var discreteDownDragPx = 0f
        detectVerticalDragGestures(
            onDragStart = {
                velocityTracker.resetTracking()
                cumulativeDragY = 0f
                discreteDownDragPx = 0f
                if (!discreteSwipeOnly) onDragStart()
            },
            onDragCancel = {
                discreteDownDragPx = 0f
                if (!discreteSwipeOnly) onDragEnd(0f)
            },
            onDragEnd = {
                val velocityY = velocityTracker.calculateVelocity().y
                if (discreteSwipeOnly) {
                    val fastFlingDown =
                        discreteDownDragPx > 0f && velocityY >= VideoSheetDragMath.COLLAPSE_VELOCITY_PX_PER_SEC
                    if (discreteDownDragPx >= discreteThresholdPx || fastFlingDown) {
                        onDiscreteSwipeDown()
                    }
                    discreteDownDragPx = 0f
                } else {
                    onDragEnd(velocityY)
                }
            },
            onVerticalDrag = { change, dragAmount ->
                // Feed cumulative displacement instead of local `change.position` so translating
                // the sheet underneath the finger never cancels out the tracked velocity.
                cumulativeDragY += dragAmount
                velocityTracker.addPosition(change.uptimeMillis, Offset(0f, cumulativeDragY))
                if (discreteSwipeOnly) {
                    discreteDownDragPx = (discreteDownDragPx + dragAmount).coerceAtLeast(0f)
                } else {
                    onDragDelta(dragAmount)
                }
            },
        )
    }

/**
 * Non-interactive visual mirror of [YouPipeNowPlayingBar] faded in behind the shrinking video
 * during a swipe-down collapse so the sheet docks seamlessly into [YouPipePlayingBottomBar].
 */
@Composable
internal fun VideoSheetMiniBarChrome(
    title: String,
    author: String,
    isPlaying: Boolean,
    alpha: Float,
    modifier: Modifier = Modifier,
) {
    if (alpha <= 0f) return
    val thumbWidthDp = (VideoSheetDragMath.MINI_PLAYER_THUMB_HEIGHT_DP *
        VideoSheetDragMath.MINI_PLAYER_THUMB_ASPECT_RATIO).dp
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(VideoSheetDragMath.MINI_PLAYER_HEIGHT_DP.dp)
            .graphicsLayer { this.alpha = alpha }
            .clearAndSetSemantics {},
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = VideoSheetDragMath.MINI_PLAYER_THUMB_PADDING_H_DP.dp,
                    vertical = VideoSheetDragMath.MINI_PLAYER_THUMB_PADDING_V_DP.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Reserves exact room for the live shrinking video slot at (12dp, 8dp).
            Spacer(Modifier.width(thumbWidthDp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (isPlaying) IconPause() else IconPlay()
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                IconClose()
            }
        }
    }
}

/** Pops all stacked [Route.VideoPage] entries down to the underlying browse screen (or Home). */
internal fun minimizeVideoPage(backStack: NavBackStack<Route>) {
    if (backStack.last() !is Route.VideoPage) return
    while (backStack.backStack.size > 1 && backStack.last() is Route.VideoPage) {
        backStack.pop()
    }
    if (backStack.last() is Route.VideoPage) {
        backStack.reset(Route.Home)
    }
}

/**
 * True when minimizing [Route.VideoPage] lands on a top-level tab route with a visible bottom
 * navigation bar (so the docked mini-player sits [com.vayunmathur.library.util.BottomNavBarHeight]
 * above the bottom edge of the video screen).
 */
internal fun landsOnBottomNavBar(backStack: NavBackStack<Route>, isExpandedWidth: Boolean): Boolean {
    if (isExpandedWidth) return false
    val below = backStack.backStack.dropLastWhile { it is Route.VideoPage }.lastOrNull() ?: return true
    return below == Route.Home ||
        below == Route.Subscriptions ||
        below == Route.History ||
        below == Route.Saved ||
        below == Route.Settings
}

private const val FULLSCREEN_SWIPE_THRESHOLD_DP = 72
