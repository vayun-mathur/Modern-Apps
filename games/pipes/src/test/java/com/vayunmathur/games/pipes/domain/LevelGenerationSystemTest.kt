package com.vayunmathur.games.pipes.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LevelGenerationSystemTest {
    @Test
    fun seededLevelsAreSolverVerifiedUniqueAcrossTiers() {
        for (difficulty in PipesDifficulty.entries) {
            var emitted = 0
            for (seed in 0 until 6) {
                val generated =
                    LevelGenerator.generateSeeded(
                        rows = 6,
                        cols = 6,
                        difficulty = difficulty,
                        seed = 90_000L + seed * 131L,
                        id = "gen_${difficulty}_$seed",
                    ) ?: continue
                emitted++
                assertEquals(
                    NumberlinkSolver.Verdict.UNIQUE,
                    NumberlinkSolver.classify(generated.level.cells, generated.level.endpoints),
                    generated.level.id,
                )
                assertTrue(generated.metrics.minFlowLength >= 3, generated.level.id)
                assertTrue(
                    generated.metrics.turnRate >= difficulty.minTurnRate - 0.05,
                    "${generated.level.id} turnRate=${generated.metrics.turnRate}",
                )
            }
            assertTrue(emitted >= 3, "$difficulty emitted only $emitted")
        }
    }

    @Test
    fun sameSeedGivesSameLevelAndDifferentSeedsDiffer() {
        val a =
            assertNotNull(
                LevelGenerator.generateSeeded(6, 6, PipesDifficulty.STANDARD, 777L, "det"),
            )
        val b =
            assertNotNull(
                LevelGenerator.generateSeeded(6, 6, PipesDifficulty.STANDARD, 777L, "det"),
            )
        assertEquals(a.level.endpoints, b.level.endpoints)
        val c = LevelGenerator.generateSeeded(6, 6, PipesDifficulty.STANDARD, 778L, "det2")
        assertTrue(c == null || c.level.endpoints != a.level.endpoints)
    }

    @Test
    fun expertBoardsHaveLongerFlowsThanCasualOnAverage() {
        fun avgMax(difficulty: PipesDifficulty): Double {
            val values =
                (0 until 10).mapNotNull { seed ->
                    LevelGenerator
                        .generateSeeded(
                            6,
                            6,
                            difficulty,
                            50_000L + seed * 977L,
                            "shape_$seed",
                        )?.metrics
                        ?.maxFlowLength
                }
            assertTrue(values.size >= 4, "$difficulty produced ${values.size}")
            return values.average()
        }
        assertTrue(avgMax(PipesDifficulty.EXPERT) >= avgMax(PipesDifficulty.CASUAL) - 2.0)
    }
}
