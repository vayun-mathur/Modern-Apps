package com.vayunmathur.notes.domain

import com.vayunmathur.notes.data.Note

/** Spacing between positions when a reordered list has to be respaced (see below). */
private const val ORDER_POSITION_STEP = 100.0

/**
 * This list's notes with positions that strictly increase in list order.
 *
 * The list renders sorted by [Note.position] (see `NotesListScreen`), so the
 * position column is the only persisted record of a drag reorder. Notes
 * created in the app, imported, or received from a peer that never reordered
 * can all carry the same position (0.0 by default): a drag between two such
 * neighbours gets their shared value as its midpoint, and a midpoint between
 * two very close fractional positions can likewise round onto a neighbour.
 * Persisting that leaves tied positions, whose rendered order falls back to
 * whatever order the database emits — the user's reorder is lost.
 *
 * A list whose positions already strictly increase is returned unchanged;
 * otherwise every note is respaced to `first.position + index * step` in the
 * given (intended) order, so the persisted positions encode that order alone.
 */
fun List<Note>.withStrictOrderPositions(): List<Note> {
    if (size < 2) {
        return if (all { it.position.isFinite() }) this else map { it.withPosition(0.0) }
    }
    if (zipWithNext().all { (a, b) -> a.position.isFinite() && b.position.isFinite() && a.position < b.position }) {
        return this
    }
    val base = first().position.takeIf { it.isFinite() } ?: 0.0
    return mapIndexed { index, note ->
        val spaced = base + index * ORDER_POSITION_STEP
        if (note.position == spaced) note else note.withPosition(spaced)
    }
}

private const val SINGLE_EDGE_OFFSET = 50.0

/**
 * Computes the reordered note list after dragging index [fromIdx] to [toIdx]
 * (both 0-based indices into this list), returning null when no move applies
 * (out of bounds, same slot, dragging an unselected row in selection mode, or
 * dragging a contiguous selection onto one of its own members).
 */
fun List<Note>.reorderNotes(
    fromIdx: Int,
    toIdx: Int,
    selectedIds: Set<Long> = emptySet(),
    isSelectionMode: Boolean = false,
    isContiguous: Boolean = true,
): List<Note>? {
    if (fromIdx !in indices || toIdx !in indices || fromIdx == toIdx) return null
    val draggedItem = this[fromIdx]
    return if (isSelectionMode && isContiguous && draggedItem.id in selectedIds) {
        reorderSelectedBlock(fromIdx, toIdx, selectedIds)
    } else if (!isSelectionMode) {
        reorderSingleNote(fromIdx, toIdx)
    } else {
        null
    }
}

private fun List<Note>.reorderSelectedBlock(
    fromIdx: Int,
    toIdx: Int,
    selectedIds: Set<Long>,
): List<Note>? {
    val targetItem = this[toIdx]
    // Dragging over another item inside the same selected block is a no-op;
    // falling through after removing selectedIds would resolve index -1 -> 0
    // and jump the whole selection to the top of the list.
    if (targetItem.id in selectedIds) return null
    val selectedInOrder = filter { it.id in selectedIds }
    val mutableList = filterNot { it.id in selectedIds }.toMutableList()
    var insertIdx = mutableList.indexOfFirst { it.id == targetItem.id }
    if (insertIdx < 0) return null
    if (toIdx > fromIdx) insertIdx++
    val prevPos = mutableList.getOrNull(insertIdx - 1)?.position?.takeIf { it.isFinite() }
    val nextPos = mutableList.getOrNull(insertIdx)?.position?.takeIf { it.isFinite() }
    val startPos = prevPos ?: ((nextPos ?: 0.0) - ORDER_POSITION_STEP)
    val endPos = nextPos ?: (startPos + ORDER_POSITION_STEP)
    val step = (endPos - startPos) / (selectedInOrder.size + 1)
    val movedItems = selectedInOrder.mapIndexed { index, item ->
        item.withPosition(startPos + step * (index + 1))
    }
    mutableList.addAll(insertIdx, movedItems)
    return mutableList.withStrictOrderPositions()
}

private fun List<Note>.reorderSingleNote(fromIdx: Int, toIdx: Int): List<Note> {
    val mutableList = toMutableList()
    val prevIdx = if (toIdx > fromIdx) toIdx else toIdx - 1
    val nextIdx = if (toIdx > fromIdx) toIdx + 1 else toIdx
    val prevPos = getOrNull(prevIdx)?.position?.takeIf { it.isFinite() }
    val nextPos = getOrNull(nextIdx)?.position?.takeIf { it.isFinite() }
    val resultItemPosition = when {
        prevPos == null -> (nextPos ?: 0.0) - SINGLE_EDGE_OFFSET
        nextPos == null -> prevPos + SINGLE_EDGE_OFFSET
        else -> (prevPos + nextPos) / 2.0
    }
    val movedItem = mutableList.removeAt(fromIdx).withPosition(resultItemPosition)
    mutableList.add(toIdx, movedItem)
    return mutableList.withStrictOrderPositions()
}
