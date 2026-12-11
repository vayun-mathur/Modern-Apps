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
    /** Mirrors whose individual removal makes the board unclearable. */
    val requiredMirrorCount: Int,
    /** Whether the board as a whole cannot be cleared with every mirror removed. */
    val requiresMirrors: Boolean,
)

/** Pure structural analysis for Arrows boards: dependency depth, mirror necessity, and difficulty mapping. */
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
            requiredMirrorCount = requiredMirrorCount(puzzle),
            requiresMirrors = requiresMirrors(puzzle),
        )
    }

    /** The same board with every mirror removed: arrows fly straight, mirrors neither bend nor block. */
    fun withoutMirrors(puzzle: ArrowsPuzzle): ArrowsPuzzle = puzzle.copy(mirrors = emptyMap())

    /**
     * Whether [puzzle] needs its mirrors, mechanically: it is clearable as it stands
     * ([ArrowsRules.solve] finds an order) and not clearable at all once every mirror is removed.
     *
     * This is strictly stronger than a mirror being *used* (lying on some arrow's route). A used
     * mirror can still be decoration: the arrow that bends through it may also have a straight way
     * out once its blockers leave, so the board clears either way. Measured on the pre-gate ladder
     * (levels 11-60), every one of 164 mirrors was used, yet only 12 of 50 boards were unclearable
     * without their mirrors. Boards with no mirrors vacuously do not require mirrors.
     */
    fun requiresMirrors(puzzle: ArrowsPuzzle): Boolean =
        puzzle.mirrors.isNotEmpty() &&
            ArrowsRules.solve(puzzle) != null &&
            ArrowsRules.solve(withoutMirrors(puzzle)) == null

    /**
     * How many mirrors are individually load-bearing: removing that mirror alone (the rest kept)
     * makes the board unclearable. A board can require mirrors collectively with no single mirror
     * counting here (each remaining mirror can substitute for a removed one), so the generator gate
     * is [requiresMirrors], and this count is the per-mirror diagnostic beside it.
     */
    fun requiredMirrorCount(puzzle: ArrowsPuzzle): Int {
        if (puzzle.mirrors.isEmpty() || ArrowsRules.solve(puzzle) == null) return 0
        return puzzle.mirrors.keys.count { mirror ->
            ArrowsRules.solve(puzzle.copy(mirrors = puzzle.mirrors - mirror)) == null
        }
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
