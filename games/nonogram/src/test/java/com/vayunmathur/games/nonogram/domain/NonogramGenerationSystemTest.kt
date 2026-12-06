package com.vayunmathur.games.nonogram.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NonogramGenerationSystemTest {
    @Test
    fun seededPuzzlesAreUniqueAndLineSolvableAcrossTiers() {
        for (difficulty in NonogramDifficulty.entries) {
            var emitted = 0
            for (seed in 0 until 10) {
                val puzzle =
                    NonogramGenerator.generateSeeded(
                        size = 10,
                        seed = 5_000L + seed * 271L,
                        difficulty = difficulty,
                    ) ?: continue
                emitted++
                assertTrue(
                    NonogramSolver.isLineSolvable(puzzle.size, puzzle.rowClues, puzzle.colClues),
                    "$difficulty seed $seed",
                )
                val solved =
                    assertNotNull(
                        NonogramSolver.solve(puzzle.size, puzzle.rowClues, puzzle.colClues),
                    )
                // Unique solution: solver recovers exactly the painted picture.
                assertEquals(puzzle.solution, solved.map { it == CellState.FILLED })
                val metrics = NonogramGenerator.metrics(puzzle)
                assertTrue(
                    metrics.filledFraction in difficulty.fillMin..difficulty.fillMax,
                    "$difficulty fill=${metrics.filledFraction}",
                )
                assertTrue(metrics.emptyOrFullLines <= 4, "degenerate lines=${metrics.emptyOrFullLines}")
                assertTrue(puzzle.filledCount > 0)
            }
            assertTrue(emitted >= 5, "$difficulty emitted $emitted")
        }
    }

    @Test
    fun sameSeedGivesSamePicture() {
        val a =
            assertNotNull(
                NonogramGenerator.generateSeeded(10, 31415L, difficulty = NonogramDifficulty.HARD),
            )
        val b =
            assertNotNull(
                NonogramGenerator.generateSeeded(10, 31415L, difficulty = NonogramDifficulty.HARD),
            )
        assertEquals(a.solution, b.solution)
    }

    @Test
    fun easyPicturesAreMoreOftenSymmetricThanHardOnes() {
        fun symmetricCount(difficulty: NonogramDifficulty): Int =
            (0 until 10).count { seed ->
                NonogramGenerator
                    .generateSeeded(
                        10,
                        8_000L + seed * 389L,
                        difficulty = difficulty,
                    )?.let { NonogramGenerator.metrics(it).symmetric } == true
            }
        assertTrue(symmetricCount(NonogramDifficulty.EASY) >= symmetricCount(NonogramDifficulty.HARD))
    }
}
