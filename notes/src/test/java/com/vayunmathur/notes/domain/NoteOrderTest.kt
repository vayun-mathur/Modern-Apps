package com.vayunmathur.notes.domain

import com.vayunmathur.notes.data.Note
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Regression tests for [withStrictOrderPositions]: a drag reorder between
 * notes that share a position must still persist an order the list's
 * `sortedBy { position }` render can reproduce. Every note created in the
 * app, imported, or created from the watch starts at position 0.0, so the
 * shared-position case is the common one, not an edge case.
 */
class NoteOrderTest {

    private fun note(id: Long, position: Double) =
        Note(id = id, title = "t$id", content = "", position = position)

    @Test
    fun `adjacent swap among equal positions survives the persisted sort`() {
        // The exact drag from the bug report: A(0) dragged below B(0) in a
        // list of never-reordered notes. The screen's midpoint of the two
        // neighbours (both 0.0) is 0.0, so the in-memory order after the
        // drag is [B, A, C], all still at 0.0.
        val afterDrag = listOf(note(2, 0.0), note(1, 0.0), note(3, 0.0))

        val persisted = afterDrag.withStrictOrderPositions()

        // However the database orders the tied rows it emits, the render
        // sort must now reproduce the dragged order from positions alone.
        val emittedInAnyOrder = listOf(persisted[1], persisted[2], persisted[0])
        assertEquals(
            listOf(2L, 1L, 3L),
            emittedInAnyOrder.sortedBy { it.position }.map { it.id },
        )
        assertTrue(persisted.zipWithNext().all { (a, b) -> a.position < b.position })
    }

    @Test
    fun `multi move among equal positions gets distinct increasing positions`() {
        // Selection-mode drag of A+B (both 0.0) below C(0): the selection
        // step computation also yields 0 for every moved row.
        val afterDrag = listOf(note(3, 0.0), note(1, 0.0), note(2, 0.0))

        val persisted = afterDrag.withStrictOrderPositions()

        assertEquals(listOf(0.0, 100.0, 200.0), persisted.map { it.position })
        assertEquals(listOf(3L, 1L, 2L), persisted.sortedBy { it.position }.map { it.id })
    }

    @Test
    fun `a midpoint that rounded onto a neighbour is respaced`() {
        // Fractional-position exhaustion: prev and next are one ulp apart,
        // so (prev + next) / 2 is not strictly between them.
        val lo = 1.0
        val hi = lo.nextUp()
        val midpoint = (lo + hi) / 2.0
        assertTrue(midpoint == lo || midpoint == hi, "precondition: midpoint collides")
        val afterDrag = listOf(note(1, lo), note(3, midpoint), note(2, hi))

        val persisted = afterDrag.withStrictOrderPositions()

        assertTrue(persisted.zipWithNext().all { (a, b) -> a.position < b.position })
        assertEquals(listOf(1L, 3L, 2L), persisted.sortedBy { it.position }.map { it.id })
    }

    @Test
    fun `an already strict order is returned unchanged`() {
        val ordered = listOf(note(1, -50.0), note(2, 0.0), note(3, 12.5))

        assertSame(ordered, ordered.withStrictOrderPositions())
        assertEquals(listOf(-50.0, 0.0, 12.5), ordered.map { it.position })
    }

    @Test
    fun `respacing keeps the first position as the anchor`() {
        val afterDrag = listOf(note(2, 30.0), note(1, 30.0))

        val persisted = afterDrag.withStrictOrderPositions()

        assertEquals(listOf(30.0, 130.0), persisted.map { it.position })
    }

    @Test
    fun `empty and single note lists are unchanged`() {
        assertEquals(emptyList(), emptyList<Note>().withStrictOrderPositions())
        val single = listOf(note(1, 0.0))
        assertSame(single, single.withStrictOrderPositions())
    }

    @Test
    fun `non-finite positions are sanitized instead of poisoning the whole list`() {
        val poisoned = listOf(note(1, Double.NaN), note(2, Double.POSITIVE_INFINITY), note(3, 5.0))
        val fixed = poisoned.withStrictOrderPositions()
        assertEquals(listOf(0.0, 100.0, 200.0), fixed.map { it.position })
        assertTrue(fixed.all { it.position.isFinite() })

        val singleNaN = listOf(note(1, Double.NaN))
        assertEquals(listOf(0.0), singleNaN.withStrictOrderPositions().map { it.position })
    }

    @Test
    fun `reorderNotes ignores dragging a contiguous selection onto one of its own items`() {
        // Regression: dragging a selected item over another selected item used
        // to look up targetItem in the list with selected items removed (-1),
        // fall back to index 0, and teleport the whole block to the top.
        val list = listOf(
            note(1, 100.0),
            note(2, 200.0),
            note(3, 300.0),
            note(4, 400.0),
        )
        val result = list.reorderNotes(
            fromIdx = 2,
            toIdx = 3,
            selectedIds = setOf(3L, 4L),
            isSelectionMode = true,
            isContiguous = true,
        )
        assertEquals(null, result)
    }

    @Test
    fun `reorderNotes moves contiguous selection and single items with strict positions`() {
        val list = listOf(
            note(1, 0.0),
            note(2, 0.0),
            note(3, 0.0),
            note(4, 0.0),
        )
        val blockMovedUp = list.reorderNotes(
            fromIdx = 2,
            toIdx = 0,
            selectedIds = setOf(3L, 4L),
            isSelectionMode = true,
            isContiguous = true,
        )!!
        assertEquals(listOf(3L, 4L, 1L, 2L), blockMovedUp.map { it.id })
        assertTrue(blockMovedUp.zipWithNext().all { (a, b) -> a.position < b.position })

        val singleMoved = list.reorderNotes(fromIdx = 3, toIdx = 1)!!
        assertEquals(listOf(1L, 4L, 2L, 3L), singleMoved.map { it.id })
        assertTrue(singleMoved.zipWithNext().all { (a, b) -> a.position < b.position })

        // Out-of-bounds (e.g. header index mapped to -1) and same-slot moves are no-ops.
        assertEquals(null, list.reorderNotes(fromIdx = 0, toIdx = -1))
        assertEquals(null, list.reorderNotes(fromIdx = 2, toIdx = 2))
        assertEquals(
            null,
            list.reorderNotes(fromIdx = 0, toIdx = 1, selectedIds = setOf(3L), isSelectionMode = true, isContiguous = true),
        )
    }
}
