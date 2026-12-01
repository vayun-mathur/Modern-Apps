package com.vayunmathur.games.unblockjam.domain

import com.vayunmathur.games.unblockjam.data.Block
import com.vayunmathur.games.unblockjam.data.Coord
import com.vayunmathur.games.unblockjam.data.Dimension
import com.vayunmathur.games.unblockjam.data.LevelData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThickMainSolverTest {
    private fun level(blocks: List<Block>) =
        LevelData(
            id = "thick-main",
            dimension = Dimension(6, 6),
            exit = Coord(6, 2),
            blocks = blocks,
            optimalMoves = 0,
        )

    @Test
    fun lowerRowBlockerShouldMakeThickMainUnsolvable() {
        // Main is 3x2 at (0,2): occupies rows 2 and 3. A fixed 1x1 wall at (5,3)
        // blocks only the lower row. The exit path is NOT clear.
        val lvl =
            level(
                listOf(
                    Block(Coord(0, 2), Dimension(3, 2), false),
                    Block(Coord(5, 3), Dimension(1, 1), true),
                ),
            )
        assertNull(
            RushHourSolver.optimalMoves(lvl),
            "expected unsolvable, solver must not drive through the wall on row 3",
        )
    }

    @Test
    fun thickMainWithBothRowsClearWinsInOne() {
        val lvl = level(listOf(Block(Coord(0, 2), Dimension(3, 2), false)))
        assertEquals(1, RushHourSolver.optimalMoves(lvl))
    }

    @Test
    fun lowerRowBlockerThatMovesAwayShouldCostTwo() {
        val lvl =
            level(
                listOf(
                    Block(Coord(0, 2), Dimension(3, 2), false),
                    Block(Coord(5, 3), Dimension(1, 2), false),
                ),
            )
        assertEquals(2, RushHourSolver.optimalMoves(lvl))
    }
}
