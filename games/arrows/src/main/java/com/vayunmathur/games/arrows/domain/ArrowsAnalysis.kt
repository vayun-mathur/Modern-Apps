package com.vayunmathur.games.arrows.domain

import com.vayunmathur.games.arrows.data.ArrowsGameState
import com.vayunmathur.games.arrows.data.ArrowsPuzzle
import com.vayunmathur.games.arrows.data.GameMode
import com.vayunmathur.games.arrows.data.STARTING_HEARTS

/** Difficulty tiers: dependency structure, not just board size, separates them. */
enum class ArrowsDifficulty(
    val openDivisor: Int,
    val minDependencyDepth: Int,
    val maxPieceLength: Int,
    val depthWeight: Int,
) {
    CASUAL(openDivisor = 3, minDependencyDepth = 1, maxPieceLength = 5, depthWeight = 0),
    STANDARD(openDivisor = 4, minDependencyDepth = 2, maxPieceLength = 5, depthWeight = 1),
    EXPERT(openDivisor = 5, minDependencyDepth = 3, maxPieceLength = 6, depthWeight = 3),
}

/** Structural facts about a board, derived from the game's own rules. */
data class ArrowsBoardMetrics(
    val pieceCount: Int,
    val openCount: Int,
    val blockedCount: Int,
    val dependencyDepth: Int,
    val mirrorUseCount: Int,
)

object ArrowsAnalysis {
    fun metrics(puzzle: ArrowsPuzzle): ArrowsBoardMetrics {
        val state =
            ArrowsGameState(
                puzzle = puzzle,
                removed = emptySet(),
                hearts = STARTING_HEARTS,
                level = 0,
                mode = GameMode.CASUAL,
            )
        val open = ArrowsRules.clearableNow(state).size
        val usedMirrors =
            puzzle.mirrors.keys.count { mirror ->
                puzzle.pieces.any { piece ->
                    ArrowsRules.exitPath(puzzle, piece.head, piece.direction)?.contains(mirror) == true
                }
            }
        return ArrowsBoardMetrics(
            pieceCount = puzzle.pieces.size,
            openCount = open,
            blockedCount = puzzle.pieces.size - open,
            dependencyDepth = dependencyDepth(puzzle),
            mirrorUseCount = usedMirrors,
        )
    }

    /**
     * Longest chain A -> B -> C ... where each arrow's cells lie on the next arrow's exit
     * route (so the next cannot leave until this one does). Cycles are cut by the visited set.
     */
    fun dependencyDepth(puzzle: ArrowsPuzzle): Int {
        if (puzzle.pieces.isEmpty()) return 0
        val blockers: Map<Int, Set<Int>> =
            puzzle.pieces.associate { piece ->
                val path = ArrowsRules.exitPath(puzzle, piece.head, piece.direction).orEmpty().toSet()
                piece.id to
                    puzzle.pieces
                        .filter { other -> other.id != piece.id && other.cells.any { it in path } }
                        .map { it.id }
                        .toSet()
            }

        fun depthFrom(
            id: Int,
            visiting: Set<Int>,
        ): Int {
            if (id in visiting) return 0
            val next = blockers[id].orEmpty()
            if (next.isEmpty()) return 1
            return 1 + next.maxOf { depthFrom(it, visiting + id) }
        }
        return puzzle.pieces.maxOf { depthFrom(it.id, emptySet()) }
    }

    /** Tier for a casual-ladder [level]; mirrors arrive at 11, depth ramps after that. */
    fun difficultyForLevel(level: Int): ArrowsDifficulty =
        when {
            level < 11 -> ArrowsDifficulty.CASUAL
            level < 40 -> ArrowsDifficulty.STANDARD
            else -> ArrowsDifficulty.EXPERT
        }
}
