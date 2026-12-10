package com.vayunmathur.launcher.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.DropPlan
import com.vayunmathur.launcher.domain.FolderMerge
import com.vayunmathur.launcher.domain.FolderRules
import com.vayunmathur.launcher.domain.GridPreview
import com.vayunmathur.launcher.domain.GridReorder
import com.vayunmathur.launcher.domain.GridSpec
import com.vayunmathur.launcher.domain.WidgetResize
import com.vayunmathur.launcher.platform.HomeActions
import com.vayunmathur.launcher.platform.WorkspaceItem
import com.vayunmathur.launcher.ui.components.CellLayout
import com.vayunmathur.launcher.ui.components.CellMetrics
import com.vayunmathur.launcher.ui.components.DragPayload

internal fun commitDrop(
    actions: HomeActions,
    payload: DragPayload,
    page: Int,
    plan: DropPlan?,
    bounds: Rect,
    metrics: CellMetrics,
): Rect? {
    val target = plan?.target ?: return null
    val landing = cellBounds(target, bounds, metrics) ?: return null
    val id = payload.itemId

    if (id == null) {
        // Not on the workspace yet: this came out of the drawer or a popup, so the drop creates the
        // row rather than moving one.
        val shortcut = payload.shortcut
        val key = payload.key
        return when {
            shortcut != null -> {
                actions.addPendingShortcutToHome(shortcut, page, target, plan.displaced)
                landing
            }
            key != null -> {
                actions.addPendingToHome(key, page, target, plan.displaced)
                landing
            }
            else -> null
        }
    }

    val unchanged = payload.origin is ContainerRef.Desktop &&
        payload.originScreen == page &&
        payload.rect == target &&
        plan.displaced.isEmpty()
    if (unchanged) return landing

    // The displaced neighbours go in the same commit, so the page never renders a state the
    // preview did not already show.
    actions.commitMove(id, ContainerRef.Desktop, page, target, 0, plan.displaced)
    return landing
}

internal fun planDrop(
    payload: DragPayload,
    at: Offset,
    pageBounds: Rect,
    metrics: CellMetrics,
    spec: GridSpec,
    placed: Map<Long, CellRect>,
    page: Int,
): DropPlan? {
    if (metrics.cellWidthPx == 0 || metrics.cellHeightPx == 0) return null
    val clampedSpan = spec.clampSpan(payload.rect)
    val (rawX, rawY) = metrics.cellAt(at.x - pageBounds.left, at.y - pageBounds.top)
    val cellX = rawX.coerceIn(0, (spec.columns - clampedSpan.spanX).coerceAtLeast(0))
    val cellY = rawY.coerceIn(0, (spec.rows - clampedSpan.spanY).coerceAtLeast(0))
    val wanted = CellRect(cellX, cellY, clampedSpan.spanX, clampedSpan.spanY)
    val fromHere = payload.origin is ContainerRef.Desktop && payload.originScreen == page
    val direction = if (fromHere) GridReorder.directionOf(payload.rect, wanted) else null
    return GridPreview.plan(spec, placed, payload.itemId, wanted, direction)
}

/**
 * The neighbours a widget resized to [candidate] displaces, or null when that step cannot be
 * taken.
 *
 * Computed from the saved layout ([placed]) on every step, never accumulated across steps.
 * Accumulating made a resize one-way: growing into a neighbour pushed it aside, and shrinking
 * back to the saved rect then found the candidate already clear (the neighbour was measured at
 * its pushed cell), so it reported nothing to restore — and releasing committed the neighbour's
 * displacement even though the widget ended at exactly the size it started. Recomputing from
 * the saved layout makes the preview a pure function of the candidate: the same candidate the
 * drag started from displaces nobody, however the finger got there.
 */
internal fun resizeDisplaced(
    spec: GridSpec,
    placed: Map<Long, CellRect>,
    widgetId: Long,
    candidate: CellRect,
    edge: WidgetResize.Edge,
): Map<Long, CellRect>? = WidgetResize.resizeWithPush(
    spec = spec,
    candidate = candidate,
    others = placed.filterKeys { it != widgetId },
    direction = WidgetResize.pushDirection(edge),
)

internal fun mergeTargetAt(
    payload: DragPayload,
    at: Offset,
    pageBounds: Rect,
    metrics: CellMetrics,
    items: List<WorkspaceItem>,
    iconSizePx: Float,
): MergeCandidate? {
    // An app straight out of the drawer has no row to fold in yet, so it lands on the grid.
    if (payload.itemId == null) return null
    if (metrics.cellWidthPx == 0 || metrics.cellHeightPx == 0) return null

    var best: MergeCandidate? = null
    for (item in items) {
        if (item.id == payload.itemId) continue
        if (!FolderRules.canMerge(payload.type, item.type)) continue
        val centre = cellBounds(item.rect, pageBounds, metrics)?.center ?: continue
        val progress = FolderMerge.mergeProgress(
            dx = at.x - centre.x,
            dy = at.y - centre.y,
            iconSizePx = iconSizePx,
            cellWidthPx = metrics.pitchXPx.toFloat(),
            cellHeightPx = metrics.pitchYPx.toFloat(),
        )
        if (progress > (best?.progress ?: 0f)) best = MergeCandidate(item.id, progress)
    }
    return best
}

/** The icon a drag is close enough to fold into, and how close - which is what the ring shows. */
internal data class MergeCandidate(val id: Long, val progress: Float)

/**
 * Where a cell is on screen, so a dropped item has somewhere to fly to.
 *
 * The leftover pixels [CellLayout] spreads over its leading cells are ignored here: only this
 * rect's centre is used, and the difference is a couple of pixels at the far edge of the grid.
 */
internal fun cellBounds(rect: CellRect, pageBounds: Rect, metrics: CellMetrics): Rect? {
    if (metrics.cellWidthPx == 0 || metrics.cellHeightPx == 0) return null
    val left = pageBounds.left + metrics.paddingLeftPx + rect.cellX * metrics.pitchXPx
    val top = pageBounds.top + metrics.paddingTopPx + rect.cellY * metrics.pitchYPx
    return Rect(
        left = left,
        top = top,
        right = left + metrics.spanWidthPx(rect.spanX),
        bottom = top + metrics.spanHeightPx(rect.spanY),
    )
}
