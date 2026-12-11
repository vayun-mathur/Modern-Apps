package com.vayunmathur.contacts.ui

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FadeVisibility
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.util.LocalHostOwnsBottomInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Draggable section scrubber for the contact list: a slim fixed-size badge on the right edge
 * whose y tracks the scroll fraction, showing the section on screen (★ for favorites, else the
 * letter), with a drag moving the list to the matching position. Auto-hides after
 * [SCROLLER_HIDE_DELAY_MS] of scroll inactivity and reappears while scrolling or dragging.
 *
 * Uses Material 3 `inverseSurface` / `inverseOnSurface` so it contrasts cleanly against both
 * `surface` and `surfaceVariant` contact rows in light and dark dynamic themes without needing
 * a border.
 *
 * [sectionIndex] maps each section key (★, then letters) to its header's flat
 * item index, in list order; the badge position and label derive from the same
 * [LazyListState] so the two never disagree.
 *
 * This must be hosted in [com.vayunmathur.library.ui.LazyListScaffold]'s `overlay` slot (a box
 * exactly the list's size), so the badge travels only along the actual list - hosted full-screen
 * it would run up behind the app bar and down behind the navigation bar.
 *
 * The bottom of the badge's travel excludes the FAB zone: the scaffold floats the FAB above
 * the navigation-bar/IME inset, so the zone's height is that inset plus the FAB's height,
 * its margin, and a gap. One FAB-zone height drives both the grab strip's bottom padding
 * (where a drag can start) and the thumb-offset scale (where the badge can sit), so the end
 * of the scale is always grabbable and the badge never slides behind the FAB; dragging the
 * badge through its full travel reaches the true end of the list.
 */
@Composable
internal fun ContactSectionScroller(
    state: LazyListState,
    sectionIndex: Map<String, Int>,
    itemCount: Int,
    modifier: Modifier = Modifier,
    hasFab: Boolean = true,
) {
    if (sectionIndex.size < 2) return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var thumbHeightPx by remember(density) {
        mutableIntStateOf(with(density) { SCROLLER_THUMB_HEIGHT.roundToPx() })
    }
    // While dragging, the badge follows the finger directly (absolute position along the track)
    // and the list is driven to match - instead of trailing the list state, which lagged behind
    // the finger and let the gesture feel like it kept getting lost.
    var dragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    var visible by remember { mutableStateOf(true) }

    LaunchedEffect(state) {
        snapshotFlow {
            Triple(
                state.isScrollInProgress || dragging,
                state.firstVisibleItemIndex,
                state.firstVisibleItemScrollOffset,
            )
        }.collectLatest { (active, _, _) ->
            visible = true
            if (!active) {
                delay(SCROLLER_HIDE_DELAY_MS)
                visible = false
            }
        }
    }

    val keys = sectionIndex.keys.toList()
    // Short (landscape) tracks clear less space above the FAB so travel stays usable
    // when the viewport is only ~300dp tall.
    val shortTrack = isCompactHeight()
    // When a host bottom bar (TabbedPagerScaffold / MainNavigation) already owns the
    // navigation-bar/IME inset below this scaffold, the FAB floats directly above the
    // scaffold's own bottom edge - do not double-count the window inset on top of it.
    val bottomWindowInsetPx =
        if (LocalHostOwnsBottomInsets.current) {
            0
        } else {
            WindowInsets.navigationBars.union(WindowInsets.ime).getBottom(density)
        }
    val fabClearancePx =
        if (hasFab) {
            with(density) { (if (shortTrack) 72.dp else 88.dp).roundToPx() }
        } else {
            0
        }
    val fabZoneHeightPx = fabZoneHeightPx(bottomWindowInsetPx, fabClearancePx)
    // The overlay box is the full scaffold content size, including the area behind the app bar and
    // the bottom padding/FAB clearance. Bound the badge's travel to the list's visible content
    // viewport - between the top content padding and the higher of the bottom content padding and
    // the FAB zone - so progress 0..1 maps cleanly onto the unobstructed list height.
    val topInsetPx by remember { derivedStateOf { state.layoutInfo.beforeContentPadding } }
    val bottomInsetPx by remember { derivedStateOf { state.layoutInfo.afterContentPadding } }
    val bottomExclusionPx = maxOf(bottomInsetPx, fabZoneHeightPx)
    val bottomLimitPx = scrollerBottomLimitPx(trackHeightPx, bottomInsetPx, fabZoneHeightPx)
    val travelPx = scrollerTravelPx(bottomLimitPx, topInsetPx, thumbHeightPx)
    val latestTopInsetPx = rememberUpdatedState(topInsetPx)
    val latestThumbHeightPx = rememberUpdatedState(thumbHeightPx)
    val latestTravelPx = rememberUpdatedState(travelPx)
    val progress = if (dragging) dragProgress else progressOf(state, itemCount)
    val thumbOffsetPx = scrollerThumbOffsetPx(progress, topInsetPx, travelPx)
    val currentKey = keys.lastOrNull { (sectionIndex[it] ?: Int.MAX_VALUE) <= state.firstVisibleItemIndex }
        ?: keys.first()

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { trackHeightPx = it.height },
    ) {
        // Right-edge grab strip active while the badge is shown or being dragged: starting a
        // vertical drag anywhere in it scrubs the list, so a finger that drifts off the narrow
        // badge mid-drag stays locked on the scrub. When hidden, touches pass straight through
        // to the list. Horizontal gestures always pass through untouched.
        //
        // The strip ends at the exact same bottom exclusion the thumb scale uses, so the
        // grabbable area and the badge's travel always agree and never overlap the FAB.
        val exclusionPadPx = with(density) { SCROLLER_GESTURE_EXCLUSION_PADDING.toPx() }
        val endPadPx = with(density) { SCROLLER_END_PADDING.toPx() }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(if (shortTrack) 48.dp else 56.dp)
                .padding(bottom = with(density) { bottomExclusionPx.toDp() })
                .then(
                    if (visible || dragging) {
                        // Stable keys: geometry is read through updated state, so a
                        // recomposition mid-drag never restarts the detector and drops the gesture.
                        Modifier.pointerInput(itemCount) {
                            fun scrubToY(yPx: Float) {
                                val p =
                                    scrollerProgressForY(
                                        yPx = yPx,
                                        topInsetPx = latestTopInsetPx.value,
                                        thumbHeightPx = latestThumbHeightPx.value,
                                        travelPx = latestTravelPx.value,
                                    )
                                dragProgress = p
                                val (target, targetOffset) = scrollTargetFor(p, state, itemCount)
                                scrollJob?.cancel()
                                scrollJob =
                                    scope.launch {
                                        runCatching { state.scrollToItem(target, targetOffset) }
                                    }
                            }
                            try {
                                detectVerticalDragGestures(
                                    onDragStart = { startOffset ->
                                        dragging = true
                                        scrubToY(startOffset.y)
                                    },
                                    onDragEnd = { dragging = false },
                                    onDragCancel = { dragging = false },
                                    onVerticalDrag = { change, _ ->
                                        change.consume()
                                        scrubToY(change.position.y)
                                    },
                                )
                            } finally {
                                dragging = false
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            FadeVisibility(
                visible = visible,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset { IntOffset(0, thumbOffsetPx) }
                        .padding(end = SCROLLER_END_PADDING),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shape = MaterialTheme.shapes.small,
                    modifier =
                        Modifier
                            // Keep Android's right-edge back gesture from firing when grabbing the
                            // badge; scoped to the visible badge + small cushion (well under the
                            // platform's 200dp edge limit) and cleared automatically when hidden.
                            .systemGestureExclusion { coords ->
                                Rect(
                                    left = -exclusionPadPx,
                                    top = -exclusionPadPx,
                                    right = coords.size.width + endPadPx,
                                    bottom = coords.size.height + exclusionPadPx,
                                )
                            }.testTag(SCROLLER_THUMB_TAG)
                            .onSizeChanged { thumbHeightPx = it.height },
                ) {
                    // Fixed preset non-square size so every letter and the star icon share the
                    // exact same footprint (a size change would shift the travel mapping mid-drag).
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(width = SCROLLER_THUMB_WIDTH, height = SCROLLER_THUMB_HEIGHT),
                    ) {
                        if (currentKey == FAVORITES_KEY) {
                            IconStar(modifier = Modifier.size(SCROLLER_ICON_SIZE))
                        } else {
                            Text(
                                text = currentKey,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Preset badge dimensions: tight ~4dp margin around `titleLarge`, taller than wide. */
internal val SCROLLER_THUMB_WIDTH = 30.dp
internal val SCROLLER_THUMB_HEIGHT = 38.dp
private val SCROLLER_ICON_SIZE = 20.dp
private val SCROLLER_END_PADDING = 8.dp
private val SCROLLER_GESTURE_EXCLUSION_PADDING = 12.dp

/** Idle delay before the section scroller hides itself. */
internal const val SCROLLER_HIDE_DELAY_MS = 1500L

/** Semantics tag for the visible section scroller badge. */
internal const val SCROLLER_THUMB_TAG = "contact-section-scroller-thumb"

/** Favorites section key for the [ContactSectionScroller]. */
internal const val FAVORITES_KEY = "favorites"
