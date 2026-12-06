package com.vayunmathur.launcher.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class TvFocusGridTest {

    @Test
    fun leftRightStayInsideRow() {
        // 13 tiles: rows of 6, 6, 1.
        assertEquals(0, TvFocusGrid.target(current = 0, rowDelta = 0, colDelta = -1, count = 13))
        assertEquals(5, TvFocusGrid.target(current = 5, rowDelta = 0, colDelta = 1, count = 13))
        assertEquals(5, TvFocusGrid.target(current = 5, rowDelta = 0, colDelta = 0, count = 13))
        assertEquals(4, TvFocusGrid.target(current = 5, rowDelta = 0, colDelta = -1, count = 13))
    }

    @Test
    fun upDownKeepColumnAndClampToShortRow() {
        assertEquals(7, TvFocusGrid.target(current = 1, rowDelta = 1, colDelta = 0, count = 13))
        // Down into the one-tile last row clamps the column to that tile.
        assertEquals(12, TvFocusGrid.target(current = 7, rowDelta = 1, colDelta = 0, count = 13))
        // Edges are no-ops (the caller then lets focus leave the Apps rows).
        assertEquals(1, TvFocusGrid.target(current = 1, rowDelta = -1, colDelta = 0, count = 13))
        assertEquals(12, TvFocusGrid.target(current = 12, rowDelta = 1, colDelta = 0, count = 13))
    }

    @Test
    fun rowsChunkAtPerRow() {
        val rows = TvFocusGrid.rows((1..13).map { "app$it" })
        assertEquals(listOf(6, 6, 1), rows.map { it.size })
        assertEquals(emptyList(), TvFocusGrid.rows(emptyList()))
    }

    @Test
    fun restoreIndexFallsBackToFirst() {
        val apps = listOf("a", "b", "c")
        assertEquals(1, TvFocusGrid.restoreIndex(apps, "b"))
        assertEquals(0, TvFocusGrid.restoreIndex(apps, "gone"))
        assertEquals(0, TvFocusGrid.restoreIndex(apps, null))
        assertEquals(-1, TvFocusGrid.restoreIndex(emptyList(), "b"))
    }
}
