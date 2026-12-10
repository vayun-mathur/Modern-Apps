package com.vayunmathur.games.logicgate.domain.sim

/** Orders a dependency graph into strongly connected groups, sources first (Tarjan). */
internal object Scheduler {
    /**
     * Groups nodes `0 until n` (except [excluded]) so every group only depends on groups before
     * it. Each entry is `(members in index order, isCyclic)`.
     */
    fun groups(
        n: Int,
        edges: List<Pair<Int, Int>>,
        excluded: Set<Int>,
    ): List<Pair<IntArray, Boolean>> {
        val adj = Array(n) { mutableListOf<Int>() }
        val selfLoop = BooleanArray(n)
        for ((a, b) in edges) {
            if (a in excluded || b in excluded) continue
            if (a == b) selfLoop[a] = true else adj[a] += b
        }
        val tarjan = Tarjan(n, adj)
        for (v in 0 until n) if (v !in excluded && tarjan.index[v] < 0) tarjan.visit(v)
        return tarjan.sccs.asReversed().map { scc ->
            val sorted = scc.sorted().toIntArray()
            sorted to (sorted.size > 1 || selfLoop[sorted[0]])
        }
    }

    private class Tarjan(
        n: Int,
        val adj: Array<MutableList<Int>>,
    ) {
        val index = IntArray(n) { -1 }
        val low = IntArray(n)
        val onStack = BooleanArray(n)
        val stack = ArrayDeque<Int>()
        val sccs = mutableListOf<List<Int>>()
        var counter = 0

        fun visit(start: Int) {
            // Iterative Tarjan DFS so deep chains (e.g. after composite inlining) never
            // overflow the JVM call stack.
            val dfsNode = IntArray(adj.size)
            val dfsEdge = IntArray(adj.size)
            var top = 0

            index[start] = counter
            low[start] = counter
            counter++
            stack.addLast(start)
            onStack[start] = true
            dfsNode[0] = start
            dfsEdge[0] = 0

            while (top >= 0) {
                val v = dfsNode[top]
                val ei = dfsEdge[top]
                val neighbors = adj[v]
                if (ei < neighbors.size) {
                    dfsEdge[top] = ei + 1
                    val w = neighbors[ei]
                    if (index[w] < 0) {
                        index[w] = counter
                        low[w] = counter
                        counter++
                        stack.addLast(w)
                        onStack[w] = true
                        top++
                        dfsNode[top] = w
                        dfsEdge[top] = 0
                    } else if (onStack[w]) {
                        low[v] = minOf(low[v], index[w])
                    }
                } else {
                    if (low[v] == index[v]) {
                        val scc = mutableListOf<Int>()
                        do {
                            val w = stack.removeLast()
                            onStack[w] = false
                            scc += w
                        } while (w != v)
                        sccs += scc
                    }
                    top--
                    if (top >= 0) {
                        val parent = dfsNode[top]
                        low[parent] = minOf(low[parent], low[v])
                    }
                }
            }
        }
    }
}
