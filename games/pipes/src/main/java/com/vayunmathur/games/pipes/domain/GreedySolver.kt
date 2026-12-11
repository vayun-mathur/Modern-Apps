package com.vayunmathur.games.pipes.domain

import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.EndpointPair
import com.vayunmathur.games.pipes.data.LevelData

/**
 * Result of a no-backtracking greedy pass over a level.
 *
 * [filledFraction] is the share of board cells greedy assigned before it stalled (or finished).
 * A level that greedy [solved] has fraction 1.0 and a valid full-cover connection of every pair;
 * a planning-heavy level stalls far below 1.0 because every remaining frontier faces a choice.
 */
data class GreedyResult(
    val filledCells: Int,
    val totalCells: Int,
    val completedFlows: Int,
    val flowCount: Int,
    val solved: Boolean,
    val assignment: Map<CellPos, Int>,
) {
    val filledFraction: Double
        get() = if (totalCells == 0) 0.0 else filledCells.toDouble() / totalCells
}

/**
 * Deterministic simulator of the greedy player the owner described: keep extending endpoints —
 * edge endpoints first — along forced or uncontested paths and through obvious corridors, and
 * never guess, branch or backtrack.
 *
 * The simulator sees only the level (cells, adjacency, endpoints), never a solution, so a wrong
 * uncontested grab can still happen; [GreedyResult.solved] therefore re-validates the final
 * assignment as a real full-cover solution instead of trusting that greedy filled the board.
 *
 * A move is made only when one of these holds for a frontier (an endpoint with no line yet, or
 * the open end of a partly drawn flow, which still needs one more line):
 *  - forced: the frontier has exactly one candidate cell left;
 *  - uncontested: exactly one of its candidate cells is claimed by no other frontier, so a
 *    greedy player grabs that cell and ignores the contested ones;
 *  - corridor: an empty cell has exactly two still-open neighbours and both belong to the same
 *    flow, so the flow must pass straight through it.
 * Candidates are empty cells, the frontier's partner endpoint, or the other open end of the
 * same flow. Frontier order is deterministic: edge cells first, then colour, then position.
 */
object GreedySolver {
    fun evaluate(level: LevelData): GreedyResult =
        evaluate(level.cells, level.adjacency, level.endpoints, level.rows, level.cols)

    fun evaluate(
        cells: Set<CellPos>,
        adjacency: Map<CellPos, List<CellPos>>,
        endpoints: List<EndpointPair>,
        rows: Int = (cells.maxOfOrNull { it.row } ?: -1) + 1,
        cols: Int = (cells.maxOfOrNull { it.col } ?: -1) + 1,
    ): GreedyResult {
        if (cells.isEmpty() || endpoints.isEmpty() || endpoints.any { it.cells.size != 2 }) {
            return GreedyResult(0, cells.size, 0, endpoints.size, false, emptyMap())
        }
        return GreedyEvaluator(cells, adjacency, endpoints, rows, cols).run()
    }

    private class GreedyEvaluator(
        private val cells: Set<CellPos>,
        private val adjacency: Map<CellPos, List<CellPos>>,
        private val endpoints: List<EndpointPair>,
        private val rows: Int,
        private val cols: Int,
    ) {
        private val partnerOf = HashMap<CellPos, CellPos>()
        private val assignment = HashMap<CellPos, Int>()
        private val degree = HashMap<CellPos, Int>()
        private val edges = mutableSetOf<Set<CellPos>>()

        init {
            endpoints.forEachIndexed { index, pair ->
                assignment[pair.cells[0]] = index
                assignment[pair.cells[1]] = index
                partnerOf[pair.cells[0]] = pair.cells[1]
                partnerOf[pair.cells[1]] = pair.cells[0]
            }
            cells.forEach { degree[it] = 0 }
        }

        fun run(): GreedyResult {
            var guard = cells.size * 4 + 16
            while (guard-- > 0) {
                if (assignment.size == cells.size && frontiers().isEmpty()) break
                if (!corridorMove() && !frontierMove()) break
            }
            val completed =
                endpoints.indices.count { index ->
                    flowConnects(index, endpoints[index].cells[0], endpoints[index].cells[1], assignment, edges)
                }
            val solved =
                assignment.size == cells.size &&
                    completed == endpoints.size &&
                    cells.all { cell -> (degree[cell] ?: 0) == required(cell) }
            return GreedyResult(
                filledCells = assignment.size,
                totalCells = cells.size,
                completedFlows = completed,
                flowCount = endpoints.size,
                solved = solved,
                assignment = assignment.toMap(),
            )
        }

        private fun required(cell: CellPos) = if (cell in partnerOf) 1 else 2

        private fun isOpen(cell: CellPos) = cell in assignment && (degree[cell] ?: 0) < required(cell)

        private fun isEdge(cell: CellPos): Boolean =
            cell.row == 0 ||
                cell.col == 0 ||
                cell.row == rows - 1 ||
                cell.col == cols - 1 ||
                (adjacency[cell] ?: emptyList()).size < 4

        private fun connect(
            a: CellPos,
            b: CellPos,
        ) {
            if (!edges.add(setOf(a, b))) return
            degree[a] = (degree[a] ?: 0) + 1
            degree[b] = (degree[b] ?: 0) + 1
        }

        private fun frontiers(): List<CellPos> =
            assignment.keys
                .filter(::isOpen)
                .sortedWith(compareBy({ if (isEdge(it)) 0 else 1 }, { assignment[it] ?: 0 }, { it.row }, { it.col }))

        private fun candidates(frontier: CellPos): List<CellPos> {
            val color = assignment[frontier] ?: return emptyList()
            return (adjacency[frontier] ?: emptyList())
                .filter { next -> isValidCandidate(frontier, next, color) }
                .sortedWith(compareBy({ it.row }, { it.col }))
        }

        private fun isValidCandidate(
            frontier: CellPos,
            next: CellPos,
            color: Int,
        ): Boolean =
            when {
                next == frontier -> false
                setOf(frontier, next) in edges -> false
                next !in assignment -> true
                // Partner endpoint, or the same flow's other open end meeting in the middle.
                assignment[next] == color && isOpen(next) -> true
                else -> false
            }

        private fun contested(
            cell: CellPos,
            excluding: CellPos,
            openFrontiers: List<CellPos>,
        ): Boolean = openFrontiers.any { other -> other != excluding && cell in (adjacency[other] ?: emptyList()) }

        private fun corridorMove(): Boolean {
            val openSet = frontiers().toSet()
            val emptyCells = cells.filter { it !in assignment }.sortedWith(compareBy({ it.row }, { it.col }))
            for (cell in emptyCells) {
                if (tryFillCorridorCell(cell, openSet)) return true
            }
            return false
        }

        private fun tryFillCorridorCell(
            cell: CellPos,
            openSet: Set<CellPos>,
        ): Boolean {
            val neighbours = adjacency[cell] ?: emptyList()
            val openNeighbours = neighbours.filter { it in openSet }
            val stillPossible = neighbours.count { next -> next !in assignment || next in openSet }
            if (stillPossible != 2 || openNeighbours.size != 2) return false
            val color = assignment[openNeighbours[0]] ?: return false
            if (assignment[openNeighbours[1]] != color) return false
            assignment[cell] = color
            connect(cell, openNeighbours[0])
            connect(cell, openNeighbours[1])
            return true
        }

        private fun frontierMove(): Boolean {
            val open = frontiers()
            for (frontier in open) {
                if (tryAdvanceFrontier(frontier, open)) return true
            }
            return false
        }

        private fun tryAdvanceFrontier(
            frontier: CellPos,
            open: List<CellPos>,
        ): Boolean {
            val options = candidates(frontier)
            if (options.isEmpty()) return false
            val color = assignment[frontier] ?: return false
            val closing = options.firstOrNull { it in assignment }
            if (closing != null) {
                connect(frontier, closing)
                return true
            }
            val chosen =
                if (options.size == 1) {
                    options.single()
                } else {
                    options.filter { !contested(it, frontier, open) }.singleOrNull()
                } ?: return false
            assignment[chosen] = color
            connect(frontier, chosen)
            return true
        }
    }

    /** Walks colour [color]'s drawn edges from [start]; true when the walk ends at [goal]. */
    private fun flowConnects(
        color: Int,
        start: CellPos,
        goal: CellPos,
        assignment: Map<CellPos, Int>,
        edges: Set<Set<CellPos>>,
    ): Boolean {
        val neighbours = HashMap<CellPos, MutableList<CellPos>>()
        for (edge in edges) {
            if (edge.size != 2) continue
            val pair = edge.toList()
            val a = pair[0]
            val b = pair[1]
            if (assignment[a] != color || assignment[b] != color) continue
            neighbours.getOrPut(a) { mutableListOf() } += b
            neighbours.getOrPut(b) { mutableListOf() } += a
        }
        var previous: CellPos? = null
        var current = start
        val seen = mutableSetOf<CellPos>()
        while (true) {
            if (!seen.add(current)) return false
            if (current == goal) return seen.size == assignment.count { it.value == color }
            val next = neighbours[current]?.firstOrNull { it != previous } ?: return false
            previous = current
            current = next
        }
    }
}
