package com.vayunmathur.launcher.ui

import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.GridSpec
import com.vayunmathur.launcher.domain.WidgetResize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression tests for [resizeDisplaced], the per-step widget-resize preview in
 * [HomeDropLogic].
 *
 * The preview used to be accumulated in `WorkspacePage` across the steps of one
 * resize: each step measured its neighbours at their already-pushed cells and
 * added that step's pushes to the running map. Growing a widget one cell right
 * and then shrinking it back to its saved size therefore still committed the
 * neighbour's displacement — the widget ended exactly where it started, but
 * the icon beside it had been moved a cell away and a hole left behind it.
 * Every step must instead be a pure function of the candidate against the
 * saved layout, so the tests below drive [resizeDisplaced] with the one saved
 * [placed] map for a whole grow-and-shrink-back sequence.
 */
class WorkspaceResizePreviewTest {

    private val spec = GridSpec(columns = 5, rows = 4, hotseatSlots = 5)

    /** Widget 1 at (0,0) spanning 2x1, with icon 9 in the cell to its right. */
    private val placed = mapOf(
        1L to CellRect(0, 0, 2, 1),
        9L to CellRect(2, 0),
    )

    @Test fun growingIntoANeighbourPushesIt() {
        assertEquals(
            mapOf(9L to CellRect(3, 0)),
            resizeDisplaced(spec, placed, 1L, CellRect(0, 0, 3, 1), WidgetResize.Edge.Right),
        )
    }

    @Test fun shrinkingBackToTheSavedSizeDisplacesNobody() {
        // Step out, then step back: both steps are judged against the saved
        // layout, so the second one restores the neighbour instead of
        // leaving the first step's push in place.
        assertEquals(
            mapOf(9L to CellRect(3, 0)),
            resizeDisplaced(spec, placed, 1L, CellRect(0, 0, 3, 1), WidgetResize.Edge.Right),
        )
        assertEquals(
            emptyMap(),
            resizeDisplaced(spec, placed, 1L, CellRect(0, 0, 2, 1), WidgetResize.Edge.Right),
        )
    }

    @Test fun growingTwoCellsPushesTheNeighbourTwoCellsFromTheSavedLayout() {
        assertEquals(
            mapOf(9L to CellRect(4, 0)),
            resizeDisplaced(spec, placed, 1L, CellRect(0, 0, 4, 1), WidgetResize.Edge.Right),
        )
    }

    @Test fun shrinkingAloneDisplacesNobody() {
        assertEquals(
            emptyMap(),
            resizeDisplaced(spec, placed, 1L, CellRect(0, 0, 1, 1), WidgetResize.Edge.Right),
        )
    }

    @Test fun growthWithNowhereToPushTheChainIsRefused() {
        val crowded = mapOf(
            1L to CellRect(0, 0, 2, 1),
            9L to CellRect(2, 0),
            8L to CellRect(3, 0),
            7L to CellRect(4, 0),
        )
        assertNull(
            resizeDisplaced(spec, crowded, 1L, CellRect(0, 0, 3, 1), WidgetResize.Edge.Right),
        )
    }
}
