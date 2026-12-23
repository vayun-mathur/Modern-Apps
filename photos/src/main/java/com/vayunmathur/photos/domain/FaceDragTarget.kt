package com.vayunmathur.photos.domain

import kotlin.math.abs

/**
 * Default fraction of a face tile's width and height around its centre that counts
 * as the merge drop zone. Dragging another face into this centre box highlights the
 * tile as a merge target; dragging outside it (near edges or gaps) reorders instead.
 */
const val DEFAULT_MERGE_ZONE_FRACTION = 0.56f

/** Live viewport bounds of one visible face tile in the People grid. */
data class FaceGridSlot(
    val key: Long,
    val index: Int,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f
}

/** Hit-test outcome for the dragged tile's current centre over the People grid. */
sealed interface FaceDragTarget {
    /** Over the dragged tile's own resting slot or an approach edge before commitment. */
    data object None : FaceDragTarget

    /** Hovering inside [targetKey]'s centre merge zone; releasing merges the two. */
    data class Merge(val targetKey: Long, val targetIndex: Int) : FaceDragTarget

    /** Crossed past a tile or into a gap at [toIndex]; shift the grid live. */
    data class Reorder(val toIndex: Int) : FaceDragTarget
}

/**
 * Classify the dragged tile's current centre ([dragCenterX], [dragCenterY]) against
 * visible grid [slots] into either a merge target, a live reorder slot, or no change.
 *
 * Approach edges (entering a later tile from its left/top or an earlier tile from its
 * right/bottom) return [FaceDragTarget.None] so a tile does not jump away while the
 * finger is moving toward its centre to merge. Crossing past the merge zone into the
 * far edge, or into an inter-tile gap, returns [FaceDragTarget.Reorder].
 */
fun resolveFaceDragTarget(
    dragCenterX: Float,
    dragCenterY: Float,
    draggingKey: Long,
    draggingIndex: Int,
    slots: List<FaceGridSlot>,
    mergeZoneFraction: Float = DEFAULT_MERGE_ZONE_FRACTION,
): FaceDragTarget {
    if (slots.isEmpty() || draggingIndex < 0) return FaceDragTarget.None

    // 1. Inner centre merge zone has highest priority.
    for (slot in slots) {
        if (slot.key == draggingKey || slot.width <= 0f || slot.height <= 0f) continue
        val halfMergeW = slot.width * (mergeZoneFraction / 2f)
        val halfMergeH = slot.height * (mergeZoneFraction / 2f)
        if (abs(dragCenterX - slot.centerX) <= halfMergeW &&
            abs(dragCenterY - slot.centerY) <= halfMergeH
        ) {
            return FaceDragTarget.Merge(targetKey = slot.key, targetIndex = slot.index)
        }
    }

    // 2. Inside a tile's outer bounds (outside its centre merge zone).
    val containing = slots.firstOrNull { slot ->
        dragCenterX >= slot.left && dragCenterX <= slot.right &&
            dragCenterY >= slot.top && dragCenterY <= slot.bottom
    }
    if (containing != null) {
        if (containing.key == draggingKey) return FaceDragTarget.None
        return resolveOuterTileEdge(dragCenterX, dragCenterY, draggingIndex, containing, mergeZoneFraction)
    }

    // 3. Outside every tile's bounds: horizontal gap, row margin, or above/below grid.
    return resolveGapOrEdge(dragCenterX, dragCenterY, draggingIndex, slots)
}

private fun resolveOuterTileEdge(
    dragCenterX: Float,
    dragCenterY: Float,
    draggingIndex: Int,
    slot: FaceGridSlot,
    mergeZoneFraction: Float,
): FaceDragTarget {
    val halfMergeW = slot.width * (mergeZoneFraction / 2f)
    val halfMergeH = slot.height * (mergeZoneFraction / 2f)
    return when {
        slot.index > draggingIndex -> {
            val pastRight = dragCenterX > slot.centerX + halfMergeW && dragCenterY >= slot.centerY - halfMergeH
            val pastBottom = dragCenterY > slot.centerY + halfMergeH
            if (pastRight || pastBottom) FaceDragTarget.Reorder(slot.index) else FaceDragTarget.None
        }
        slot.index < draggingIndex -> {
            val pastLeft = dragCenterX < slot.centerX - halfMergeW && dragCenterY <= slot.centerY + halfMergeH
            val pastTop = dragCenterY < slot.centerY - halfMergeH
            if (pastLeft || pastTop) FaceDragTarget.Reorder(slot.index) else FaceDragTarget.None
        }
        else -> FaceDragTarget.None
    }
}

private fun resolveGapOrEdge(
    dragCenterX: Float,
    dragCenterY: Float,
    draggingIndex: Int,
    slots: List<FaceGridSlot>,
): FaceDragTarget {
    val rowSlots = slots
        .filter { dragCenterY >= it.top && dragCenterY <= it.bottom }
        .sortedBy { it.left }

    if (rowSlots.isNotEmpty()) {
        val first = rowSlots.first()
        if (dragCenterX < first.left) {
            val to = if (draggingIndex > first.index) first.index else (first.index - 1).coerceAtLeast(0)
            return if (to != draggingIndex) FaceDragTarget.Reorder(to) else FaceDragTarget.None
        }
        val last = rowSlots.last()
        if (dragCenterX > last.right) {
            val maxIndex = slots.maxOf { it.index }
            val to = if (draggingIndex < last.index) last.index else (last.index + 1).coerceAtMost(maxIndex)
            return if (to != draggingIndex) FaceDragTarget.Reorder(to) else FaceDragTarget.None
        }
        val leftNeighbor = rowSlots.lastOrNull { it.centerX < dragCenterX }
        val rightNeighbor = rowSlots.firstOrNull { it.centerX >= dragCenterX }
        if (leftNeighbor != null && rightNeighbor != null) {
            if (draggingIndex == leftNeighbor.index || draggingIndex == rightNeighbor.index) {
                return FaceDragTarget.None
            }
            val to = when {
                draggingIndex < leftNeighbor.index -> leftNeighbor.index
                draggingIndex > rightNeighbor.index -> rightNeighbor.index
                else -> return FaceDragTarget.None
            }
            return if (to != draggingIndex) FaceDragTarget.Reorder(to) else FaceDragTarget.None
        }
        return FaceDragTarget.None
    }

    val minTop = slots.minOf { it.top }
    val maxBottom = slots.maxOf { it.bottom }
    return when {
        dragCenterY < minTop -> {
            val firstIndex = slots.minOf { it.index }
            if (draggingIndex > firstIndex) FaceDragTarget.Reorder(firstIndex) else FaceDragTarget.None
        }
        dragCenterY > maxBottom -> {
            val lastIndex = slots.maxOf { it.index }
            if (draggingIndex < lastIndex) FaceDragTarget.Reorder(lastIndex) else FaceDragTarget.None
        }
        // Narrow horizontal gutter between rows: stay put so vertical drags can reach a merge target.
        else -> FaceDragTarget.None
    }
}

/** Return a copy of [items] with the element at [fromIndex] moved to [toIndex]. */
fun <T> reorderList(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex == toIndex || fromIndex !in items.indices || toIndex !in items.indices) return items
    val result = items.toMutableList()
    val moved = result.removeAt(fromIndex)
    result.add(toIndex, moved)
    return result
}
