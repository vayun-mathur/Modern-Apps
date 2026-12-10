package com.vayunmathur.contacts.ui

import androidx.compose.foundation.lazy.LazyListState
import kotlin.math.roundToInt

/**
 * Height of the FAB zone at the bottom of the track: the bottom window inset the FAB
 * floats above ([bottomWindowInsetPx], navigation bars union IME when not already owned
 * by a host bottom bar) plus the clearance above that inset ([clearanceAboveInsetPx]:
 * FAB height + bottom margin + gap). The badge and any drag starting on it stay above
 * this zone.
 */
internal fun fabZoneHeightPx(
    bottomWindowInsetPx: Int,
    clearanceAboveInsetPx: Int,
): Int = (bottomWindowInsetPx + clearanceAboveInsetPx).coerceAtLeast(0)

/**
 * Lowest y (in track coordinates) the badge's bottom edge may reach: the higher of the
 * list's bottom content inset and the FAB zone, measured up from the track bottom.
 */
internal fun scrollerBottomLimitPx(
    trackHeightPx: Int,
    afterContentPaddingPx: Int,
    fabZoneHeightPx: Int,
): Int = (trackHeightPx - maxOf(afterContentPaddingPx, fabZoneHeightPx)).coerceAtLeast(0)

/**
 * Distance the badge's top edge travels between scroll progress 0 and 1: from the top
 * content inset to [scrollerBottomLimitPx] minus the badge's own height, so at progress
 * 1 the badge's bottom sits exactly on the FAB-excluded limit and the list is at its
 * true end.
 */
internal fun scrollerTravelPx(
    bottomLimitPx: Int,
    topInsetPx: Int,
    thumbHeightPx: Int,
): Int = (bottomLimitPx - topInsetPx - thumbHeightPx).coerceAtLeast(0)

/** Badge top-edge offset for a scroll [progress] within its FAB-excluded travel. */
internal fun scrollerThumbOffsetPx(
    progress: Float,
    topInsetPx: Int,
    travelPx: Int,
): Int = topInsetPx + (progress.coerceIn(0f, 1f) * travelPx).roundToInt()

/**
 * Scroll progress `0f..1f` for a vertical pointer coordinate [yPx] (in track coordinates)
 * along the badge's travel `[topInsetPx, topInsetPx + travelPx]`, centered on the badge
 * ([thumbHeightPx]). Touching at or below the bottom of the travel (just above the FAB)
 * always yields `1f`.
 */
internal fun scrollerProgressForY(
    yPx: Float,
    topInsetPx: Int,
    thumbHeightPx: Int,
    travelPx: Int,
): Float {
    if (travelPx <= 0) return 0f
    val centered = yPx - topInsetPx - thumbHeightPx / 2f
    return (centered / travelPx.toFloat()).coerceIn(0f, 1f)
}

/**
 * Scroll fraction 0 (top) to 1 (last item bottom at the content viewport bottom):
 * scrolled pixels over the true scrollable distance (accounting for content padding
 * and item spacing), pinned to 0/1 at the list's actual scroll bounds so heterogeneous
 * row heights never leave the badge short of either extreme.
 */
internal fun progressOf(
    state: LazyListState,
    itemCount: Int,
): Float {
    if (itemCount <= 0) return 0f
    if (!state.canScrollBackward) return 0f
    if (!state.canScrollForward) return 1f
    val (avgStep, total) = scrollableMetrics(state, itemCount) ?: return 0f
    val scrolled = state.firstVisibleItemIndex * avgStep + state.firstVisibleItemScrollOffset
    return (scrolled / total).coerceIn(0f, 1f)
}

/**
 * Inverse of [progressOf]: the `(index, scrollOffset)` whose scroll fraction equals [progress],
 * accounting for content padding and item spacing, and pinning `progress >= 1f` to the last
 * item so dragging to the end of the scrollbar always reaches the true bottom of the list even
 * when header and contact rows have different heights.
 */
internal fun scrollTargetFor(
    progress: Float,
    state: LazyListState,
    itemCount: Int,
): Pair<Int, Int> {
    if (itemCount <= 0) return 0 to 0
    val clamped = progress.coerceIn(0f, 1f)
    if (clamped <= 0f) return 0 to 0
    if (clamped >= 1f) return (itemCount - 1) to 0
    val (avgStep, total) = scrollableMetrics(state, itemCount) ?: return 0 to 0
    val scrolled = clamped * total
    val index = (scrolled / avgStep).toInt().coerceIn(0, itemCount - 1)
    val offset = (scrolled - index * avgStep).toInt().coerceAtLeast(0)
    return index to offset
}

private fun scrollableMetrics(
    state: LazyListState,
    itemCount: Int,
): Pair<Float, Float>? {
    val info = state.layoutInfo
    val contentViewportH =
        (info.viewportEndOffset - info.viewportStartOffset - info.beforeContentPadding - info.afterContentPadding)
            .coerceAtLeast(1)
    val spacing = info.mainAxisItemSpacing
    val avgStep =
        info.visibleItemsInfo
            .map { it.size + spacing }
            .average()
            .takeIf { !it.isNaN() }
            ?.toFloat()
            ?: return null
    if (avgStep <= 0f) return null
    val total = (avgStep * itemCount - spacing - contentViewportH).coerceAtLeast(0f)
    if (total <= 0f) return null
    return avgStep to total
}
