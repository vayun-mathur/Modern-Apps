package com.vayunmathur.games.pipes.domain

import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.EndpointPair
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.data.computeAdjacency
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GreedySolverTest {
    private fun level(
        rows: Int,
        cols: Int,
        vararg ends: Pair<CellPos, CellPos>,
    ): LevelData {
        val cells = LevelGenerator.rectangularCells(rows, cols)
        return LevelData(
            id = "greedy_test",
            rows = rows,
            cols = cols,
            cells = cells,
            adjacency = computeAdjacency(cells),
            renderPositions = null,
            endpoints = ends.mapIndexed { index, (a, b) -> EndpointPair(index, listOf(a, b)) },
            bridges = emptySet(),
            optimalMoves = ends.size,
        )
    }

    @Test
    fun trivialStraightColumnsAreFullyGreedySolvable() {
        val result =
            GreedySolver.evaluate(
                level(
                    3,
                    3,
                    CellPos(0, 0) to CellPos(2, 0),
                    CellPos(0, 1) to CellPos(2, 1),
                    CellPos(0, 2) to CellPos(2, 2),
                ),
            )
        assertTrue(result.solved, result.toString())
        assertEquals(1.0, result.filledFraction)
        assertEquals(3, result.completedFlows)
    }

    @Test
    fun singleEdgeFlowIsFullyGreedySolvable() {
        val result = GreedySolver.evaluate(level(1, 4, CellPos(0, 0) to CellPos(0, 3)))
        assertTrue(result.solved)
        assertEquals(1.0, result.filledFraction)
    }

    @Test
    fun interiorCrossingEndpointsStallGreedyImmediately() {
        // Every interior frontier has two uncontested escape cells and contested middle cells:
        // there is no forced first move, so a no-guessing player can only place the endpoints.
        val result =
            GreedySolver.evaluate(
                level(
                    5,
                    5,
                    CellPos(1, 1) to CellPos(3, 3),
                    CellPos(1, 3) to CellPos(3, 1),
                ),
            )
        assertFalse(result.solved)
        assertEquals(4, result.filledCells)
        assertTrue(result.filledFraction <= 0.20, "fraction=${result.filledFraction}")
    }

    @Test
    fun uniqueWorkedExampleIsGreedySolvableWhichIsWhyGenerationMustFilter() {
        // The solver-verified UNIQUE 3x4 board from NumberlinkSolverTest: uniqueness alone
        // does not imply planning — greedy edge/forced moves solve this board completely,
        // which is exactly the failure mode the generator's greedy gate rejects.
        val board =
            level(
                3,
                4,
                CellPos(0, 0) to CellPos(1, 2),
                CellPos(0, 3) to CellPos(2, 1),
                CellPos(1, 1) to CellPos(2, 0),
            )
        assertEquals(NumberlinkSolver.Verdict.UNIQUE, NumberlinkSolver.classify(board.cells, board.endpoints))
        val result = GreedySolver.evaluate(board)
        assertTrue(result.solved, result.toString())
        assertEquals(1.0, result.filledFraction)
    }

    @Test
    fun planningHeavyUniqueBoardStallsGreedy() {
        // Handcrafted arrangement with mostly interior endpoints: greedy stalls far below a
        // full board because its frontiers face contested interior choices.
        val board =
            level(
                5,
                5,
                CellPos(1, 2) to CellPos(3, 1),
                CellPos(1, 4) to CellPos(4, 2),
                CellPos(0, 1) to CellPos(3, 3),
                CellPos(2, 2) to CellPos(4, 4),
            )
        val result = GreedySolver.evaluate(board)
        assertFalse(result.solved, result.toString())
        assertTrue(result.filledFraction < 0.90, "fraction=${result.filledFraction}")
    }

    @Test
    fun greedyEvaluationIsDeterministic() {
        val board =
            level(
                5,
                5,
                CellPos(1, 1) to CellPos(3, 3),
                CellPos(1, 3) to CellPos(3, 1),
            )
        assertEquals(GreedySolver.evaluate(board), GreedySolver.evaluate(board))
    }
}
