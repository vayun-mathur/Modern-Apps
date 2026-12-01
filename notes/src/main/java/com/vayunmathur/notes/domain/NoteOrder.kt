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
    if (size < 2) return this
    if (zipWithNext().all { (a, b) -> a.position < b.position }) return this
    val base = first().position
    return mapIndexed { index, note ->
        val spaced = base + index * ORDER_POSITION_STEP
        if (note.position == spaced) note else note.withPosition(spaced)
    }
}
