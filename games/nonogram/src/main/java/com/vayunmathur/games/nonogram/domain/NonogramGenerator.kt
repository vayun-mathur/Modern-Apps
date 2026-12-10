package com.vayunmathur.games.nonogram.domain

import com.vayunmathur.games.nonogram.data.NonogramPuzzle
import kotlin.random.Random

/**
 * Paints a random pattern, derives its clues, and keeps it only if [NonogramSolver] can crack it
 * without guessing.
 *
 * Most random patterns fail that test, which is why this loops. Rejection sampling is cheap here
 * because the check is line propagation over a grid of at most 15 — a handful of milliseconds — so a
 * few dozen attempts still finish fast enough to run on a background dispatcher while a spinner
 * shows. This is the opposite trade to `games/pipes`, whose win condition needs a full-board
 * uniqueness proof too slow to attempt on device.
 */

/** Difficulty tiers: picture structure and clue density, not just grid size. */
enum class NonogramDifficulty(
    val fillMin: Double,
    val fillMax: Double,
    val shapeChance: Double,
    val symmetricChance: Double,
) {
    EASY(fillMin = 0.30, fillMax = 0.55, shapeChance = 0.70, symmetricChance = 0.80),
    STANDARD(fillMin = 0.38, fillMax = 0.62, shapeChance = 0.50, symmetricChance = 0.45),
    HARD(fillMin = 0.36, fillMax = 0.60, shapeChance = 0.35, symmetricChance = 0.10),
}

/** Structural facts about a generated picture. */
data class NonogramMetrics(
    val filledFraction: Double,
    val clueCount: Int,
    val emptyOrFullLines: Int,
    val symmetric: Boolean,
)

fun nonogramDifficultyForLevel(level: Int): NonogramDifficulty =
    when {
        level <= 8 -> NonogramDifficulty.EASY
        level <= 20 -> NonogramDifficulty.STANDARD
        else -> NonogramDifficulty.HARD
    }

/** Generates deterministic, solver-verified nonogram puzzles and computes puzzle metrics. */
object NonogramGenerator {
    /** Metrics of [puzzle]'s intended picture, for difficulty assertions and tuning. */
    fun metrics(puzzle: NonogramPuzzle): NonogramMetrics {
        val size = puzzle.size
        val symmetric =
            (0 until size).all { r ->
                (0 until size).all { c -> puzzle.solution[r * size + c] == puzzle.solution[r * size + (size - 1 - c)] }
            }
        var lines = 0
        for (r in 0 until size) {
            val row = (0 until size).map { puzzle.solution[r * size + it] }
            if (row.none { it } || row.all { it }) lines++
        }
        for (c in 0 until size) {
            val col = (0 until size).map { puzzle.solution[it * size + c] }
            if (col.none { it } || col.all { it }) lines++
        }
        return NonogramMetrics(
            filledFraction = if (size == 0) 0.0 else puzzle.filledCount.toDouble() / (size * size),
            clueCount = puzzle.rowClues.sumOf { it.size } + puzzle.colClues.sumOf { it.size },
            emptyOrFullLines = lines,
            symmetric = symmetric,
        )
    }

    /**
     * A puzzle of [size] that line logic alone can finish, or null if [attempts] candidates all
     * needed guesswork.
     *
     * Returning null rather than looping forever keeps the caller in control: it can widen the search
     * with a fresh seed instead of blocking the UI indefinitely on a bad starting point.
     */
    fun generate(
        size: Int,
        rng: Random,
        fillRatio: Double = DEFAULT_FILL_RATIO,
        attempts: Int = DEFAULT_ATTEMPTS,
        shouldContinue: () -> Boolean = { true },
        difficulty: NonogramDifficulty = NonogramDifficulty.STANDARD,
    ): NonogramPuzzle? {
        repeat(attempts) {
            // Cooperative cancellation: this loop is pure CPU with no
            // suspension points, so a cancelled caller (collectLatest
            // dropping a stale load when the level/mode flips) would
            // otherwise keep burning a core to the end of the search and
            // starve its own replacement — on a 4-core box a handful of
            // zombie searches can stall the live one past any timeout.
            if (!shouldContinue()) return null
            val candidate = paintThemed(size, rng, fillRatio, difficulty)
            // An all-blank grid is technically line-solvable and completely pointless to play.
            if (candidate.none { it }) return@repeat
            val puzzle = NonogramPuzzle.from(size, candidate)
            if (!isAcceptable(size, puzzle, difficulty)) return@repeat
            // Uniqueness: line-solvable already forces one solution; verify the solver
            // recovers exactly the painted picture so no second picture fits the clues.
            val solved = NonogramSolver.solve(size, puzzle.rowClues, puzzle.colClues) ?: return@repeat
            if (solved.map { it == CellState.FILLED } != candidate) return@repeat
            return puzzle
        }
        return null
    }

    /** Degenerate-board gate: fill band per tier, and few fully empty/full lines. */
    private fun isAcceptable(
        size: Int,
        puzzle: NonogramPuzzle,
        difficulty: NonogramDifficulty,
    ): Boolean {
        val m = metrics(puzzle)
        if (m.filledFraction < difficulty.fillMin || m.filledFraction > difficulty.fillMax) return false
        if (m.emptyOrFullLines > maxOf(2, size / 3)) return false
        return true
    }

    /**
     * Picture-like painting: themed shapes and grown blobs first, uniform noise only as a
     * fallback, with optional left-right symmetry (recognisable pictures solve more kindly).
     */
    private fun paintThemed(
        size: Int,
        rng: Random,
        fillRatio: Double,
        difficulty: NonogramDifficulty,
    ): List<Boolean> {
        val roll = rng.nextDouble()
        var grid =
            when {
                roll < difficulty.shapeChance -> paintShape(size, rng)
                roll < difficulty.shapeChance + 0.30 -> paintBlobs(size, rng, fillRatio)
                else -> paint(size, rng, fillRatio)
            }
        if (rng.nextDouble() < difficulty.symmetricChance) grid = mirrored(grid, size)
        // A little noise keeps shapes from being pure stencils the clues give away at a glance.
        return grid.map { if (rng.nextDouble() < NOISE_FLIP) !it else it }
    }

    private fun mirrored(
        grid: List<Boolean>,
        size: Int,
    ): List<Boolean> =
        List(size * size) { i ->
            val r = i / size
            val c = i % size
            grid[r * size + minOf(c, size - 1 - c)]
        }

    private fun paintShape(
        size: Int,
        rng: Random,
    ): List<Boolean> {
        val center = (size - 1) / 2.0
        val radius = size * (0.28 + rng.nextDouble() * 0.22)
        val kind = rng.nextInt(5)
        return List(size * size) { i ->
            val r = i / size
            val c = i % size
            when (kind) {
                0 -> r == 0 || c == 0 || r == size - 1 || c == size - 1 // frame
                1 -> kotlin.math.abs(r - center) + kotlin.math.abs(c - center) <= radius // diamond
                2 -> {
                    val d = maxOf(kotlin.math.abs(r - center), kotlin.math.abs(c - center))
                    d <= radius && d >= radius - 1.5 // ring
                }
                3 -> r == size / 2 || c == size / 2 // cross
                else -> (r + c) % 3 != 0 // diagonal stripes
            }
        }
    }

    /** Grown clusters: random-walk growth from a few seeds reads as a picture, not static. */
    private fun paintBlobs(
        size: Int,
        rng: Random,
        fillRatio: Double,
    ): List<Boolean> {
        val grid = MutableList(size * size) { false }
        val target = (size * size * fillRatio).toInt().coerceAtLeast(1)
        var filled = 0
        var guard = 0
        while (filled < target && guard < target * 40) {
            guard++
            var cell = rng.nextInt(size * size)
            repeat(rng.nextInt(3, 10)) {
                if (!grid[cell]) {
                    grid[cell] = true
                    filled++
                }
                val r = cell / size
                val c = cell % size
                val options =
                    listOfNotNull(
                        if (r > 0) cell - size else null,
                        if (r < size - 1) cell + size else null,
                        if (c > 0) cell - 1 else null,
                        if (c < size - 1) cell + 1 else null,
                    )
                if (options.isNotEmpty()) cell = options.random(rng)
            }
        }
        return grid
    }

    /**
     * A puzzle for [size], retrying with derived seeds until one is found.
     *
     * Every seed is a pure function of [seed], so the same level number always yields the same
     * puzzle however many rounds it takes — that is what lets saved progress stay valid.
     */
    fun generateSeeded(
        size: Int,
        seed: Long,
        rounds: Int = DEFAULT_ROUNDS,
        shouldContinue: () -> Boolean = { true },
    ): NonogramPuzzle? = generateSeeded(size, seed, rounds, NonogramDifficulty.STANDARD, shouldContinue)

    /** Seeded puzzle shaped by [difficulty]; same seed always yields the same picture. */
    fun generateSeeded(
        size: Int,
        seed: Long,
        rounds: Int = DEFAULT_ROUNDS,
        difficulty: NonogramDifficulty,
        shouldContinue: () -> Boolean = { true },
    ): NonogramPuzzle? {
        for (round in 0 until rounds) {
            if (!shouldContinue()) return null
            generate(
                size,
                Random(seed + round * SEED_STRIDE),
                shouldContinue = shouldContinue,
                difficulty = difficulty,
            )?.let { return it }
        }
        return null
    }

    /** Independent coin flips per cell. Simple, and the solver filters out the unfair results. */
    private fun paint(
        size: Int,
        rng: Random,
        fillRatio: Double,
    ): List<Boolean> = List(size * size) { rng.nextDouble() < fillRatio }

    /**
     * Roughly half filled. Much sparser and the picture is mostly blank; much denser and the clues
     * collapse into a few long runs that give the whole thing away.
     */
    const val DEFAULT_FILL_RATIO = 0.55

    private const val NOISE_FLIP = 0.06

    private const val DEFAULT_ATTEMPTS = 60

    /** Rounds the seeded search runs per attempt; retries add more rounds beyond this base. */
    const val DEFAULT_ROUNDS = 8

    /** Extra rounds each generation retry adds, so a retry widens a search that found nothing. */
    const val RETRY_EXTRA_ROUNDS = 8

    /** Keeps the per-round seeds far apart so consecutive rounds do not repaint near-identical grids. */
    private const val SEED_STRIDE = 1_000_003L
}
