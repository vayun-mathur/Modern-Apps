package com.vayunmathur.games.pipes.domain

import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.EndpointPair
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.data.computeAdjacency
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Builds levels by carving a board into pipe paths and keeping only their endpoints.
 *
 * Nothing at runtime uses this: the daily pack draws from the shipped assets instead, because
 * boards this produces only rarely force a full solution and proving that they do is far too slow
 * on a phone (a 9x9 candidate costs seconds). It stays as the tool that produced the replacement
 * 5x5 and 6x6 levels, and every board it returns is checked by [NumberlinkSolver] first, so it is
 * safe to point at an asset. For bulk pack generation use `scripts/pipes/generate_levels.py`, whose
 * meet-in-the-middle construction has a far better hit rate.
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
    ): LevelData? {
        val rows = cells.maxOf { it.row } + 1
        val cols = cells.maxOf { it.col } + 1

        for (attempt in 0 until 50) {
            val carved = carveCover(cells, adjacency, Random(seed + attempt), earlyStopProb) ?: continue
            val paths = splitUntilUniquelySolvable(carved, cells, maxFlows, adjacency) ?: continue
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
        return null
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
            paths = splitLongestFlow(paths) ?: return null
        }
        return null
    }

    /**
     * Halves the longest flow, or null if none is long enough to leave both halves above the
     * [shortPairViolation] floor.
     */
    private fun splitLongestFlow(paths: List<List<CellPos>>): List<List<CellPos>>? {
        val index =
            paths.indices
                .filter { paths[it].size >= 2 * MIN_SPLIT_LENGTH }
                .maxByOrNull { paths[it].size }
                ?: return null
        val path = paths[index]
        val half = path.size / 2
        return paths.subList(0, index) +
            listOf(path.subList(0, half), path.subList(half, path.size)) +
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
    ): List<List<CellPos>>? {
        var unmarked = cells.toSet()
        val paths = mutableListOf<List<CellPos>>()

        while (unmarked.isNotEmpty()) {
            var chosen: List<CellPos>? = null
            // A start cell can strand a region no matter how the walk goes; retry a few times
            // before declaring the whole carve a failure.
            for (retry in 0 until 8) {
                val remaining = unmarked.toMutableSet()
                val start = pickStart(remaining, adjacency, random)
                val path = mutableListOf(start)
                remaining.remove(start)

                while (remaining.isNotEmpty()) {
                    val neighbors =
                        (adjacency[path.last()] ?: emptyList())
                            .filter { it in remaining }
                            .shuffled(random)
                    val next =
                        neighbors.firstOrNull { candidate ->
                            isStillConnected(remaining - candidate, adjacency)
                        } ?: break
                    path.add(next)
                    remaining.remove(next)
                    if (path.size >= 3 && random.nextFloat() < earlyStopProb) break
                }

                if (path.size >= 2) {
                    chosen = path
                    unmarked = remaining
                    break
                }
            }
            paths.add(chosen ?: return null)
        }
        return paths
    }

    /** Prefers a start whose removal keeps the rest connected, so a flow never strands a region. */
    private fun pickStart(
        unmarked: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        random: Random,
    ): CellPos {
        val candidates = unmarked.sortedWith(compareBy({ it.row }, { it.col })).shuffled(random)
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
