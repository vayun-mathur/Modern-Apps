package com.vayunmathur.games.pipes.domain

import com.vayunmathur.games.pipes.data.CellPos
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
        endpoints: List<com.vayunmathur.games.pipes.data.EndpointPair>,
        rows: Int = (cells.maxOfOrNull { it.row } ?: -1) + 1,
        cols: Int = (cells.maxOfOrNull { it.col } ?: -1) + 1,
    ): GreedyResult {
        if (cells.isEmpty() || endpoints.isEmpty() || endpoints.any { it.cells.size != 2 }) {
            return GreedyResult(0, cells.size, 0, endpoints.size, false, emptyMap())
        }
        val colorOf = HashMap<CellPos, Int>()
        val partnerOf = HashMap<CellPos, CellPos>()
        endpoints.forEachIndexed { index, pair ->
            colorOf[pair.cells[0]] = index
            colorOf[pair.cells[1]] = index
            partnerOf[pair.cells[0]] = pair.cells[1]
            partnerOf[pair.cells[1]] = pair.cells[0]
        }
        val assignment = HashMap<CellPos, Int>(colorOf)
        val degree = HashMap<CellPos, Int>()
        cells.forEach { degree[it] = 0 }
        val edges = mutableSetOf<Set<CellPos>>()

        fun isEndpoint(cell: CellPos) = cell in partnerOf

        fun required(cell: CellPos) = if (isEndpoint(cell)) 1 else 2

        fun isOpen(cell: CellPos) = cell in assignment && (degree[cell] ?: 0) < required(cell)

        fun isEdge(cell: CellPos): Boolean =
            cell.row == 0 ||
                cell.col == 0 ||
                cell.row == rows - 1 ||
                cell.col == cols - 1 ||
                (adjacency[cell] ?: emptyList()).size < 4

        fun connect(
            a: CellPos,
            b: CellPos,
        ) {
            if (!edges.add(setOf(a, b))) return
            degree[a] = (degree[a] ?: 0) + 1
            degree[b] = (degree[b] ?: 0) + 1
        }

        fun frontiers(): List<CellPos> =
            assignment.keys
                .filter { isOpen(it) }
                .sortedWith(compareBy({ if (isEdge(it)) 0 else 1 }, { assignment[it] ?: 0 }, { it.row }, { it.col }))

        fun candidates(frontier: CellPos): List<CellPos> {
            val color = assignment.getValue(frontier)
            return (adjacency[frontier] ?: emptyList())
                .filter { next ->
                    when {
                        next == frontier -> false
                        setOf(frontier, next) in edges -> false
                        next !in assignment -> true
                        // Partner endpoint, or the same flow's other open end meeting in the middle.
                        assignment[next] == color && isOpen(next) -> true
                        else -> false
                    }
                }.sortedWith(compareBy({ it.row }, { it.col }))
        }

        fun contested(
            cell: CellPos,
            excluding: CellPos,
            openFrontiers: List<CellPos>,
        ): Boolean = openFrontiers.any { other -> other != excluding && cell in (adjacency[other] ?: emptyList()) }

        fun corridorMove(): Boolean {
            val open = frontiers()
            val openSet = open.toSet()
            val emptyCells = cells.filter { it !in assignment }.sortedWith(compareBy({ it.row }, { it.col }))
            for (cell in emptyCells) {
                val openNeighbours =
                    (adjacency[cell] ?: emptyList()).filter { it in openSet }
                val stillPossible =
                    (adjacency[cell] ?: emptyList()).filter { next ->
                        next !in assignment || next in openSet
                    }
                if (stillPossible.size == 2 && openNeighbours.size == 2) {
                    val colors = openNeighbours.map { assignment.getValue(it) }.distinct()
                    if (colors.size == 1) {
                        assignment[cell] = colors.single()
                        connect(cell, openNeighbours[0])
                        connect(cell, openNeighbours[1])
                        return true
                    }
                }
            }
            return false
        }

        fun frontierMove(): Boolean {
            val open = frontiers()
            for (frontier in open) {
                val options = candidates(frontier)
                if (options.isEmpty()) continue
                val color = assignment.getValue(frontier)
                val closing = options.filter { it in assignment }
                if (closing.isNotEmpty()) {
                    val target = closing.first()
                    connect(frontier, target)
                    return true
                }
                val uncontested = options.filter { !contested(it, frontier, open) }
                val chosen =
                    when {
                        options.size == 1 -> options.single()
                        uncontested.size == 1 -> uncontested.single()
                        else -> continue
                    }
                assignment[chosen] = color
                connect(frontier, chosen)
                return true
            }
            return false
        }

        var guard = cells.size * 4 + 16
        while (guard-- > 0) {
            if (assignment.size == cells.size && frontiers().isEmpty()) break
            if (corridorMove()) continue
            if (frontierMove()) continue
            break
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
            val (a, b) = edge.toList().let { it[0] to it[1] }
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
