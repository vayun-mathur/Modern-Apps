package com.vayunmathur.games.pipes.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AntiGreedyGenerationTest {
    private fun generated(
        difficulty: PipesDifficulty,
        seeds: IntRange = 0..11,
        size: Int = 6,
    ): List<GeneratedPipesLevel> =
        seeds.mapNotNull { seed ->
            LevelGenerator.generateSeeded(
                size,
                size,
                difficulty,
                10_000L + seed * 977L,
                "anti_${difficulty}_${size}_$seed",
            )
        }

    @Test
    fun generatedLevelsPerTierAreUniqueAndBelowGreedyThreshold() {
        for (difficulty in PipesDifficulty.entries) {
            val levels = generated(difficulty)
            assertTrue(levels.size >= 3, "$difficulty emitted only ${levels.size}")
            for (generatedLevel in levels) {
                val level = generatedLevel.level
                assertEquals(
                    NumberlinkSolver.Verdict.UNIQUE,
                    NumberlinkSolver.classify(level.cells, level.endpoints),
                    level.id,
                )
                val greedy = GreedySolver.evaluate(level)
                assertTrue(
                    greedy.filledFraction <= difficulty.maxGreedyFraction,
                    "${level.id} greedy=${greedy.filledFraction} tier=$difficulty",
                )
                assertEquals(greedy.filledFraction, generatedLevel.metrics.greedyFraction, level.id)
                assertTrue(
                    generatedLevel.metrics.interiorEndpointFraction >= difficulty.minInteriorEndpointFraction,
                    "${level.id} interior=${generatedLevel.metrics.interiorEndpointFraction}",
                )
                assertTrue(
                    generatedLevel.metrics.decoyAdjacencies >= difficulty.minDecoyAdjacencies,
                    "${level.id} decoys=${generatedLevel.metrics.decoyAdjacencies}",
                )
                assertTrue(!greedy.solved || difficulty == PipesDifficulty.CASUAL, level.id)
            }
        }
    }

    @Test
    fun greedyResistanceIncreasesWithTier() {
        fun average(difficulty: PipesDifficulty) = generated(difficulty).map { it.metrics.greedyFraction }.average()
        val casual = average(PipesDifficulty.CASUAL)
        val standard = average(PipesDifficulty.STANDARD)
        val expert = average(PipesDifficulty.EXPERT)
        assertTrue(casual > standard, "casual=$casual standard=$standard")
        assertTrue(standard > expert, "standard=$standard expert=$expert")
        assertTrue(expert <= PipesDifficulty.EXPERT.maxGreedyFraction, "expert=$expert")
    }

    @Test
    fun antiGreedyGenerationIsDeterministicPerSeed() {
        for (difficulty in PipesDifficulty.entries) {
            val a = assertNotNull(LevelGenerator.generateSeeded(6, 6, difficulty, 42_424L, "det_a"))
            val b = assertNotNull(LevelGenerator.generateSeeded(6, 6, difficulty, 42_424L, "det_a"))
            assertEquals(a.level.endpoints, b.level.endpoints, difficulty.name)
            assertEquals(a.metrics, b.metrics, difficulty.name)
        }
    }

    @Test
    fun standardAndExpertBoardsUseInteriorAndCrossBoardStructure() {
        for (difficulty in listOf(PipesDifficulty.STANDARD, PipesDifficulty.EXPERT)) {
            val levels = generated(difficulty)
            assertTrue(levels.isNotEmpty(), difficulty.name)
            assertTrue(
                levels.all { it.metrics.interiorEndpointFraction >= 0.35 },
                "$difficulty interiors=${levels.map { it.metrics.interiorEndpointFraction }}",
            )
            assertTrue(
                levels.all { it.metrics.crossFlowInterfaces > 0 },
                "$difficulty interfaces=${levels.map { it.metrics.crossFlowInterfaces }}",
            )
            assertTrue(
                levels.all { it.metrics.maxEndpointSpan >= 3 },
                "$difficulty spans=${levels.map { it.metrics.maxEndpointSpan }}",
            )
        }
    }
}
