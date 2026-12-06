package com.vayunmathur.games.arrows.domain

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ArrowsGenerationSystemTest {
    @Test
    fun seededBoardsAreSolverVerifiedAcrossTiers() {
        for (difficulty in ArrowsDifficulty.entries) {
            var emitted = 0
            for (seed in 0 until 8) {
                val puzzle =
                    ArrowsGenerator.generateSeeded(
                        cols = 7,
                        rows = 9,
                        targetPieces = 14,
                        mirrorCount = 2,
                        seed = 12_000L + seed * 733L,
                        difficulty = difficulty,
                    ) ?: continue
                emitted++
                val order = assertNotNull(ArrowsRules.solve(puzzle), "seed $seed $difficulty")
                assertEquals(puzzle.pieces.size, order.size)
                val metrics = ArrowsAnalysis.metrics(puzzle)
                assertTrue(metrics.openCount < metrics.pieceCount, "all open: $difficulty seed $seed")
                assertTrue(metrics.mirrorUseCount == puzzle.mirrors.size, "unused mirror")
            }
            assertTrue(emitted >= 4, "$difficulty emitted $emitted")
        }
    }

    @Test
    fun expertBoardsHaveDeeperDependenciesThanCasualOnAverage() {
        fun avgDepth(difficulty: ArrowsDifficulty): Double {
            val values =
                (0 until 8).mapNotNull { seed ->
                    ArrowsGenerator
                        .generateSeeded(
                            7,
                            9,
                            14,
                            2,
                            30_000L + seed * 991L,
                            difficulty = difficulty,
                        )?.let { ArrowsAnalysis.dependencyDepth(it) }
                }
            assertTrue(values.size >= 4, "$difficulty produced ${values.size}")
            return values.average()
        }
        assertTrue(avgDepth(ArrowsDifficulty.EXPERT) >= avgDepth(ArrowsDifficulty.CASUAL))
    }

    @Test
    fun sameSeedGivesSameBoard() {
        val a =
            assertNotNull(
                ArrowsGenerator.generateSeeded(6, 8, 12, 0, 4242L, difficulty = ArrowsDifficulty.STANDARD),
            )
        val b =
            assertNotNull(
                ArrowsGenerator.generateSeeded(6, 8, 12, 0, 4242L, difficulty = ArrowsDifficulty.STANDARD),
            )
        assertEquals(a.pieces, b.pieces)
        assertEquals(a.mirrors, b.mirrors)
    }

    @Test
    fun generateWithSeededRandomIsDeterministic() {
        val a = ArrowsGenerator.generate(6, 8, 12, 0, Random(99))
        val b = ArrowsGenerator.generate(6, 8, 12, 0, Random(99))
        assertEquals(a?.pieces, b?.pieces)
    }
}
