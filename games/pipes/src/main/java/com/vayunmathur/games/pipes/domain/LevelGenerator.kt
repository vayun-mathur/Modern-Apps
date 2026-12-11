package com.vayunmathur.games.pipes.domain

import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.EndpointPair
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.data.computeAdjacency
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Difficulty tiers for generated boards: structure, not just size, separates them.
 *
 * Anti-greedy pressure rises with the tier: [maxGreedyFraction] caps how much of the board the
 * no-backtracking [GreedySolver] may fill, [minInteriorEndpointFraction] and
 * [minDecoyAdjacencies] keep endpoints off the edge and next to rival endpoints, and the carve
 * weights ([edgeAvoidance], [awayFromStartWeight], [interfaceWeight]) steer paths away from
 * edge-hugging forced corridors, away from their own start first, and along rival flows so
 * corridors are contested. CASUAL keeps the friendly carve and only rejects near-total
 * greedy solves. Attempts are bounded per tier ([maxGenerationAttempts]); this generator is an
 * offline asset tool, never a runtime path — on-device generation would need a far smaller cap.
 */
enum class PipesDifficulty(
    val earlyStopProb: Float,
    val minTurnRate: Double,
    val flowScale: Double,
    val maxGreedyFraction: Double,
    val minInteriorEndpointFraction: Double,
    val minDecoyAdjacencies: Int,
    val maxGenerationAttempts: Int,
    val edgeAvoidance: Double,
    val awayFromStartWeight: Double,
    val interfaceWeight: Double,
) {
    CASUAL(
        earlyStopProb = 0.20f,
        minTurnRate = 0.08,
        flowScale = 1.0,
        maxGreedyFraction = 0.95,
        minInteriorEndpointFraction = 0.0,
        minDecoyAdjacencies = 0,
        maxGenerationAttempts = 500,
        edgeAvoidance = 0.0,
        awayFromStartWeight = 0.0,
        interfaceWeight = 0.0,
    ),
    STANDARD(
        earlyStopProb = 0.25f,
        minTurnRate = 0.15,
        flowScale = 1.0,
        maxGreedyFraction = 0.70,
        minInteriorEndpointFraction = 0.35,
        minDecoyAdjacencies = 1,
        maxGenerationAttempts = 1000,
        edgeAvoidance = 1.2,
        awayFromStartWeight = 0.6,
        interfaceWeight = 0.8,
    ),
    EXPERT(
        earlyStopProb = 0.12f,
        minTurnRate = 0.22,
        flowScale = 0.8,
        maxGreedyFraction = 0.55,
        minInteriorEndpointFraction = 0.50,
        minDecoyAdjacencies = 1,
        maxGenerationAttempts = 1200,
        edgeAvoidance = 2.0,
        awayFromStartWeight = 0.9,
        interfaceWeight = 1.1,
    ),
}

/** Structural facts about a generated board's (unique) solution. */
data class PipesLevelMetrics(
    val flowCount: Int,
    val flowLengths: List<Int>,
    val totalTurns: Int,
    val turnRate: Double,
    val minFlowLength: Int,
    val maxFlowLength: Int,
    /** Share of cells the greedy simulator fills; lower means more planning is required. */
    val greedyFraction: Double = 1.0,
    val interiorEndpointFraction: Double = 0.0,
    /** Endpoint cells sitting next to a different flow's endpoint (tempting wrong joins). */
    val decoyAdjacencies: Int = 0,
    /** Solution edges shared between two different flows; higher means more interleaving. */
    val crossFlowInterfaces: Int = 0,
    /** Largest Manhattan distance between a flow's two endpoints. */
    val maxEndpointSpan: Int = 0,
)

/** A generated level together with the metrics of the carve that solves it. */
data class GeneratedPipesLevel(
    val level: LevelData,
    val metrics: PipesLevelMetrics,
)

/**
 * Builds levels by carving a board into pipe paths and keeping only their endpoints.
 *
 * Nothing at runtime uses this: the daily pack draws from the shipped assets instead, because
 * boards this produces only rarely force a full solution and proving that they do is far too slow
 * on a phone (a 9x9 candidate costs seconds). It stays as the tool that produced the replacement
 * 5x5 and 6x6 levels, and every board it returns is checked by [NumberlinkSolver] first, so it is
 * safe to point at an asset. For bulk pack generation use `scripts/pipes/generate_levels.py`, whose
 * meet-in-the-middle construction has a far better hit rate.
 *
 * Generation is bounded: at most [PipesDifficulty.maxGenerationAttempts] carves per call
 * (500 CASUAL / 1000 STANDARD / 1200 EXPERT), each paying for at most a handful of solver proofs
 * while splitting. That is an offline budget — seconds per keeper on large boards — and is why
 * nothing generates levels on a phone at runtime.
 */
object LevelGenerator {
    fun rectangularCells(
        rows: Int,
        cols: Int,
    ): Set<CellPos> =
        buildSet {
            for (r in 0 until rows) for (c in 0 until cols) add(CellPos(r, c))
        }

    /**
     * Carves [cells] into pipe paths seeded by [seed], returning null if no attempt produced a
     * board with at most [maxFlows] flows that survives [shortPairViolation] and has the carve as
     * its only solution.
     *
     * [earlyStopProb] controls flow length: higher means more, shorter flows.
     */
    fun generateLevel(
        cells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        maxFlows: Int,
        seed: Long,
        id: String,
        earlyStopProb: Float = 0.25f,
        bridges: Set<CellPos> = emptySet(),
        renderPositions: Map<CellPos, com.vayunmathur.games.pipes.data.RenderPos>? = null,
        portals: Map<CellPos, CellPos> = emptyMap(),
        grid: String = "square",
        difficulty: PipesDifficulty = PipesDifficulty.STANDARD,
    ): LevelData? =
        generateWithMetrics(
            cells,
            adjacency,
            maxFlows,
            seed,
            id,
            earlyStopProb,
            bridges,
            renderPositions,
            portals,
            grid,
            difficulty,
        )?.level

    /** Seeded rectangular board for [difficulty]; same seed always yields the same level. */
    fun generateSeeded(
        rows: Int,
        cols: Int,
        difficulty: PipesDifficulty,
        seed: Long,
        id: String,
    ): GeneratedPipesLevel? {
        val cells = rectangularCells(rows, cols)
        val adjacency = computeAdjacency(cells)
        val maxFlows = (flowCeiling(cells) * difficulty.flowScale).roundToInt().coerceAtLeast(3)
        return generateWithMetrics(
            cells,
            adjacency,
            maxFlows,
            seed,
            id,
            difficulty.earlyStopProb,
            difficulty = difficulty,
        )
    }

    /** Like [generateLevel] but also returns the solution metrics used for difficulty shaping. */
    fun generateWithMetrics(
        cells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        maxFlows: Int,
        seed: Long,
        id: String,
        earlyStopProb: Float = 0.25f,
        bridges: Set<CellPos> = emptySet(),
        renderPositions: Map<CellPos, com.vayunmathur.games.pipes.data.RenderPos>? = null,
        portals: Map<CellPos, CellPos> = emptyMap(),
        grid: String = "square",
        difficulty: PipesDifficulty = PipesDifficulty.STANDARD,
    ): GeneratedPipesLevel? {
        if (cells.isEmpty()) return null
        val rows = cells.maxOf { it.row } + 1
        val cols = cells.maxOf { it.col } + 1
        // Anti-greedy gates only apply where the real solver does: square boards. Custom
        // topologies (hex, portals, wrap) are hand-authored variants and stay exempt.
        val squareAdjacency = computeAdjacency(cells)
        val isSquare =
            adjacency.all { (cell, neighbors) -> neighbors.toSet() == squareAdjacency[cell]?.toSet() }

        for (attempt in 0 until difficulty.maxGenerationAttempts) {
            // Stride attempts far apart so seed N's later attempts never replay seed N+1's
            // first attempt (rejection sampling reaches deep into the attempt range).
            val random = Random(seed * 1_000_003L + attempt)
            val carved = carveCover(cells, adjacency, random, earlyStopProb, difficulty) ?: continue
            if (!passesPreSplitGates(carved, cells, isSquare, difficulty)) continue
            val paths = splitUntilUniquelySolvable(carved, cells, maxFlows, adjacency, random) ?: continue
            val level =
                buildLevelData(
                    id = id,
                    rows = rows,
                    cols = cols,
                    cells = cells,
                    adjacency = adjacency,
                    renderPositions = renderPositions,
                    paths = paths,
                    bridges = bridges,
                    portals = portals,
                    grid = grid,
                )
            val metrics = metricsOf(paths, level)
            if (passesPostSplitGates(metrics, isSquare, difficulty)) {
                return GeneratedPipesLevel(level, metrics)
            }
        }
        return null
    }

    private fun passesPreSplitGates(
        carved: List<List<CellPos>>,
        cells: Set<CellPos>,
        isSquare: Boolean,
        difficulty: PipesDifficulty,
    ): Boolean =
        turnRate(carved) >= difficulty.minTurnRate &&
            !shortPairViolation(carved) &&
            (!isSquare || interiorEndpointFraction(carved, cells) >= difficulty.minInteriorEndpointFraction)

    private fun passesPostSplitGates(
        metrics: PipesLevelMetrics,
        isSquare: Boolean,
        difficulty: PipesDifficulty,
    ): Boolean =
        !isSquare ||
            (
                metrics.greedyFraction <= difficulty.maxGreedyFraction &&
                    metrics.interiorEndpointFraction >= difficulty.minInteriorEndpointFraction &&
                    metrics.decoyAdjacencies >= difficulty.minDecoyAdjacencies
            )

    private fun buildLevelData(
        id: String,
        rows: Int,
        cols: Int,
        cells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        renderPositions: Map<CellPos, com.vayunmathur.games.pipes.data.RenderPos>?,
        paths: List<List<CellPos>>,
        bridges: Set<CellPos>,
        portals: Map<CellPos, CellPos>,
        grid: String,
    ): LevelData {
        val endpoints =
            paths.mapIndexed { index, path ->
                EndpointPair(index, listOf(path.first(), path.last()))
            }
        return LevelData(
            id = id,
            rows = rows,
            cols = cols,
            cells = cells,
            adjacency = adjacency,
            renderPositions = renderPositions,
            endpoints = endpoints,
            bridges = bridges,
            optimalMoves = endpoints.size,
            portals = portals,
            grid = grid,
        )
    }

    private fun isEdgeCell(
        cell: CellPos,
        adjacency: Map<CellPos, List<CellPos>>,
    ): Boolean {
        val maxDegree = adjacency.values.maxOfOrNull { it.size } ?: 4
        return (adjacency[cell] ?: emptyList()).size < maxDegree
    }

    private fun interiorEndpointFraction(
        paths: List<List<CellPos>>,
        cells: Set<CellPos>,
    ): Double {
        val adjacency = computeAdjacency(cells)
        val ends = paths.flatMap { listOf(it.first(), it.last()) }
        if (ends.isEmpty()) return 0.0
        return ends.count { !isEdgeCell(it, adjacency) }.toDouble() / ends.size
    }

    private fun decoyAdjacencies(
        paths: List<List<CellPos>>,
        adjacency: Map<CellPos, List<CellPos>>,
    ): Int {
        val owner = HashMap<CellPos, Int>()
        paths.forEachIndexed { index, path -> listOf(path.first(), path.last()).forEach { owner[it] = index } }
        var count = 0
        for ((cell, flow) in owner) {
            for (next in adjacency[cell] ?: emptyList()) {
                val other = owner[next]
                if (other != null && other != flow && cell.row * 1000 + cell.col < next.row * 1000 + next.col) count++
            }
        }
        return count
    }

    private fun crossFlowInterfaces(
        paths: List<List<CellPos>>,
        adjacency: Map<CellPos, List<CellPos>>,
    ): Int {
        val owner = HashMap<CellPos, Int>()
        paths.forEachIndexed { index, path -> path.forEach { owner[it] = index } }
        var count = 0
        for ((cell, flow) in owner) {
            for (next in adjacency[cell] ?: emptyList()) {
                val other = owner[next]
                if (other != null && other != flow && cell.row * 1000 + cell.col < next.row * 1000 + next.col) count++
            }
        }
        return count
    }

    /** Turns (direction changes) per step over all paths; straight runs score near zero. */
    private fun turnRate(paths: List<List<CellPos>>): Double {
        var turns = 0
        var steps = 0
        for (path in paths) {
            steps += (path.size - 1).coerceAtLeast(0)
            for (i in 1 until path.size - 1) {
                val dr1 = path[i].row - path[i - 1].row
                val dc1 = path[i].col - path[i - 1].col
                val dr2 = path[i + 1].row - path[i].row
                val dc2 = path[i + 1].col - path[i].col
                if (dr1 != dr2 || dc1 != dc2) turns++
            }
        }
        return if (steps == 0) 0.0 else turns.toDouble() / steps
    }

    private fun metricsOf(
        paths: List<List<CellPos>>,
        level: LevelData? = null,
    ): PipesLevelMetrics {
        val lengths = paths.map { it.size }
        var turns = 0
        for (path in paths) {
            for (i in 1 until path.size - 1) {
                if (path[i].row - path[i - 1].row != path[i + 1].row - path[i].row ||
                    path[i].col - path[i - 1].col != path[i + 1].col - path[i].col
                ) {
                    turns++
                }
            }
        }
        val steps = lengths.sumOf { (it - 1).coerceAtLeast(0) }
        val adjacency = level?.adjacency ?: computeAdjacency(paths.flatten().toSet())
        val cells = level?.cells ?: paths.flatten().toSet()
        return PipesLevelMetrics(
            flowCount = paths.size,
            flowLengths = lengths,
            totalTurns = turns,
            turnRate = if (steps == 0) 0.0 else turns.toDouble() / steps,
            minFlowLength = lengths.minOrNull() ?: 0,
            maxFlowLength = lengths.maxOrNull() ?: 0,
            greedyFraction = if (level != null) GreedySolver.evaluate(level).filledFraction else 1.0,
            interiorEndpointFraction = interiorEndpointFraction(paths, cells),
            decoyAdjacencies = decoyAdjacencies(paths, adjacency),
            crossFlowInterfaces = crossFlowInterfaces(paths, adjacency),
            maxEndpointSpan =
                paths.maxOfOrNull { path ->
                    kotlin.math.abs(path.first().row - path.last().row) +
                        kotlin.math.abs(path.first().col - path.last().col)
                } ?: 0,
        )
    }

    /**
     * A carve covers every cell, but only its endpoints survive into the level, and a long flow's
     * endpoints usually admit a shorter route. That leaves the board joinable without filling it,
     * which [com.vayunmathur.games.pipes.platform.PipesViewModel] refuses to score as a win — the
     * player connects everything and nothing happens. Bug #552.
     *
     * Cutting a flow in two pins down the middle of its route without disturbing the cover, so keep
     * cutting the longest flow until the endpoints admit only the carve. Returns null once the board
     * is out of room for more pairs, which means this carve cannot be salvaged.
     */
    private fun splitUntilUniquelySolvable(
        carved: List<List<CellPos>>,
        cells: Set<CellPos>,
        maxFlows: Int,
        adjacency: Map<CellPos, List<CellPos>> = computeAdjacency(cells),
        random: Random = Random(0),
    ): List<List<CellPos>>? {
        // Custom topologies (hex degree-6, wrap long-range edges, bridges, portals) are out of
        // scope for NumberlinkSolver, which assumes the 4-neighbour grid. Only gate square boards
        // on uniqueness; variant packs are hand-authored and exempt.
        val isSquare =
            adjacency.all { (cell, neighbors) ->
                neighbors.toSet() == computeAdjacency(cells)[cell]?.toSet()
            }
        var paths = carved
        while (paths.size <= maxFlows) {
            if (!shortPairViolation(paths)) {
                if (!isSquare) return paths
                val endpoints =
                    paths.mapIndexed { index, path ->
                        EndpointPair(index, listOf(path.first(), path.last()))
                    }
                val verdict = NumberlinkSolver.classify(cells, endpoints)
                if (verdict == NumberlinkSolver.Verdict.UNIQUE) return paths
                // NONE is impossible (the carve is a solution) and UNDECIDED means the search gave
                // up, so in both cases splitting further is the only way forward.
            }
            paths = splitLongestFlow(paths, random) ?: return null
        }
        return null
    }

    /**
     * Halves the longest flow, or null if none is long enough to leave both halves above the
     * [shortPairViolation] floor.
     */
    private fun splitLongestFlow(
        paths: List<List<CellPos>>,
        random: Random = Random(0),
    ): List<List<CellPos>>? {
        val index =
            paths.indices
                .filter { paths[it].size >= 2 * MIN_SPLIT_LENGTH }
                .maxByOrNull { paths[it].size }
                ?: return null
        val path = paths[index]
        // Split in the middle third (seeded) rather than always at the exact half, so the
        // pinned midpoint does not become a predictable landmark on every board.
        val lo = MIN_SPLIT_LENGTH
        val hi = path.size - MIN_SPLIT_LENGTH
        val midLo = lo + (hi - lo) / 3
        val midHi = hi - (hi - lo) / 3
        val cut = if (midHi > midLo) midLo + random.nextInt(midHi - midLo + 1) else path.size / 2
        return paths.subList(0, index) +
            listOf(path.subList(0, cut), path.subList(cut, path.size)) +
            paths.subList(index + 1, paths.size)
    }

    /**
     * Path-cover with a dynamic number of flows: keep carving connectivity-preserving paths until
     * every cell is used. A port of `carve_cover` in `scripts/pipes/generate_levels.py`, which is
     * what produced the shipped packs.
     *
     * The flow count has to be an output rather than an input. Fixing it up front forces the final
     * path to be a Hamiltonian walk over whatever is left, which almost never exists above a 7x7
     * board.
     */
    private fun carveCover(
        cells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        random: Random,
        earlyStopProb: Float,
        difficulty: PipesDifficulty = PipesDifficulty.CASUAL,
    ): List<List<CellPos>>? {
        var unmarked = cells.toSet()
        val paths = mutableListOf<List<CellPos>>()
        val completedCells = mutableSetOf<CellPos>()

        while (unmarked.isNotEmpty()) {
            var chosen: List<CellPos>? = null
            // A start cell can strand a region no matter how the walk goes; retry a few times
            // before declaring the whole carve a failure.
            for (retry in 0 until 8) {
                val remaining = unmarked.toMutableSet()
                val start = pickStart(remaining, adjacency, random, difficulty)
                val path = mutableListOf(start)
                remaining.remove(start)

                while (remaining.isNotEmpty()) {
                    val current = path.last()
                    val scored =
                        (adjacency[current] ?: emptyList())
                            .filter { it in remaining }
                            .map { candidate ->
                                candidate to
                                    carveScore(
                                        candidate,
                                        current,
                                        path,
                                        completedCells,
                                        adjacency,
                                        random,
                                        difficulty,
                                    )
                            }.sortedWith(
                                compareByDescending<Pair<CellPos, Double>> {
                                    it.second
                                }.thenBy { it.first.row }.thenBy { it.first.col },
                            )
                    val next =
                        scored
                            .firstOrNull { (candidate, _) ->
                                isStillConnected(remaining - candidate, adjacency)
                            }?.first ?: break
                    path.add(next)
                    remaining.remove(next)
                    if (path.size >= 5 && random.nextFloat() < earlyStopProb) break
                }

                if (path.size >= 4) {
                    chosen = path
                    unmarked = remaining
                    break
                }
            }
            val finished = chosen ?: return null
            paths.add(finished)
            completedCells += finished
        }
        return paths
    }

    /**
     * Order in which the walk tries neighbours. CASUAL is a pure seeded shuffle; harder tiers
     * demote edge cells (forced corridors greedy feeds on), reward stepping away from the
     * flow's start, expanding the flow's span across the board, and running alongside flows
     * already carved (interleaving, so later corridors are contested by a rival).
     */
    private fun carveScore(
        candidate: CellPos,
        current: CellPos,
        path: List<CellPos>,
        completedCells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        random: Random,
        difficulty: PipesDifficulty,
    ): Double {
        var score = random.nextDouble()
        if (!hasWeightedCarve(difficulty)) return score
        if (isEdgeCell(candidate, adjacency)) score -= difficulty.edgeAvoidance
        val start = path.first()
        val awayNow = kotlin.math.abs(current.row - start.row) + kotlin.math.abs(current.col - start.col)
        val awayNext = kotlin.math.abs(candidate.row - start.row) + kotlin.math.abs(candidate.col - start.col)
        if (awayNext > awayNow) score += difficulty.awayFromStartWeight
        if ((adjacency[candidate] ?: emptyList()).any { it in completedCells }) score += difficulty.interfaceWeight
        if (expandsBoundingBox(candidate, path)) score += 0.5
        return score
    }

    private fun hasWeightedCarve(difficulty: PipesDifficulty): Boolean =
        difficulty.edgeAvoidance != 0.0 ||
            difficulty.awayFromStartWeight != 0.0 ||
            difficulty.interfaceWeight != 0.0

    private fun expandsBoundingBox(
        candidate: CellPos,
        path: List<CellPos>,
    ): Boolean {
        val minRow = path.minOfOrNull { it.row } ?: candidate.row
        val maxRow = path.maxOfOrNull { it.row } ?: candidate.row
        val minCol = path.minOfOrNull { it.col } ?: candidate.col
        val maxCol = path.maxOfOrNull { it.col } ?: candidate.col
        val outsideRow = candidate.row < minRow || candidate.row > maxRow
        val outsideCol = candidate.col < minCol || candidate.col > maxCol
        return outsideRow || outsideCol
    }

    /** Prefers a start whose removal keeps the rest connected, so a flow never strands a region. */
    private fun pickStart(
        unmarked: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        random: Random,
        difficulty: PipesDifficulty = PipesDifficulty.CASUAL,
    ): CellPos {
        val candidates =
            unmarked
                .sortedWith(compareBy({ it.row }, { it.col }))
                .map { cell ->
                    var score = random.nextDouble()
                    if (difficulty.edgeAvoidance > 0.0 && !isEdgeCell(cell, adjacency)) {
                        score += difficulty.edgeAvoidance
                    }
                    cell to score
                }.sortedWith(
                    compareByDescending<Pair<CellPos, Double>> {
                        it.second
                    }.thenBy { it.first.row }.thenBy { it.first.col },
                ).map { it.first }
        return candidates.firstOrNull { isStillConnected(unmarked - it, adjacency) }
            ?: candidates.first()
    }

    /**
     * Rejects boards whose pairs sit so close together that the puzzle solves itself. Mirrors
     * `short_pair_violation` in `scripts/pipes/generate_levels.py`: no touching endpoints, at most
     * one pair with a single cell between, and at most two pairs with two or fewer.
     */
    private fun shortPairViolation(paths: List<List<CellPos>>): Boolean {
        if (paths.any { it.size <= 2 }) return true
        if (paths.count { it.size == 3 } > 1) return true
        if (paths.count { it.size <= 4 } > 2) return true
        return false
    }

    private fun isStillConnected(
        cells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
    ): Boolean {
        if (cells.size <= 1) return true
        val start = cells.first()
        val visited = mutableSetOf(start)
        val queue = ArrayDeque<CellPos>()
        queue.add(start)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (neighbor in adjacency[current] ?: emptyList()) {
                if (neighbor in cells && neighbor !in visited) {
                    visited.add(neighbor)
                    queue.add(neighbor)
                }
            }
        }
        return visited.size == cells.size
    }

    /** Max flows for a board of this size, keeping puzzles sparse with longer flows. */
    fun flowCeiling(cells: Set<CellPos>): Int = maxOf(4, (cells.size / 5f).roundToInt())

    /** Shortest flow [splitLongestFlow] will produce, so its output always clears length 4. */
    private const val MIN_SPLIT_LENGTH = 5

    fun generatePack(
        name: String,
        cells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        levelCount: Int,
        maxFlows: Int,
        seed: Long,
        bridges: Set<CellPos> = emptySet(),
        renderPositions: Map<CellPos, com.vayunmathur.games.pipes.data.RenderPos>? = null,
        portals: Map<CellPos, CellPos> = emptyMap(),
        grid: String = "square",
    ): List<LevelData> =
        (0 until levelCount).mapNotNull { i ->
            val currentSeed = seed + i * 100
            val id = "${name.replace("×", "x").replace(" ", "_")}_${String.format(Locale.ROOT, "%03d", i + 1)}"
            generateLevel(cells, adjacency, maxFlows, currentSeed, id, 0.25f, bridges, renderPositions, portals, grid)
        }
}
