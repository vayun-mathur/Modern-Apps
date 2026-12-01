package com.vayunmathur.games.logicgate.domain.model

/**
 * Every placeable chip: the built-ins plus the player's [customs]. Custom specs are resolved once
 * up front (so the catalog is immutable and safe to share with the verifier's thread); a component
 * that contains itself, directly or not, resolves to nothing and drops out like an unknown chip,
 * as does one nested more than [MAX_DEPTH] components deep (the simulator's inlining cap).
 */
class ChipCatalog(
    val customs: List<CustomChip> = emptyList(),
) {
    private val byId: Map<String, CustomChip> = customs.associateBy { it.id }
    private val specs: Map<String, ChipSpec>

    init {
        // A component is placeable exactly when its own containment height — itself plus the
        // tallest component inside it — fits the cap. Heights are worked out leaf-first with a
        // queue (never recursing, so a deep persisted chain cannot overflow the stack, and never
        // depending on the order components are listed in: a depth measured along one resolving
        // walk would let cached children shortcut the count and disagree with the simulator,
        // which inlines at most MAX_DEPTH layers from whichever chip is placed). A component on
        // or above a containment cycle never becomes ready, so it resolves to nothing too.
        val gates =
            byId.mapValues { (_, chip) ->
                chip.board.circuit.nodes
                    .filterIsInstance<Gate>()
            }
        val deps = gates.mapValues { (_, gs) -> gs.map { it.chipId }.filter { it in byId }.distinct() }
        val parents = HashMap<String, MutableList<String>>()
        for ((id, ds) in deps) for (d in ds) parents.getOrPut(d) { mutableListOf() } += id
        val unresolved = HashMap<String, Int>()
        val tallestChild = HashMap<String, Int>()
        val height = HashMap<String, Int>()
        val cost = HashMap<String, Int>()
        val queue = ArrayDeque<String>()
        for (id in byId.keys) {
            val pending = deps[id].orEmpty().size
            unresolved[id] = pending
            if (pending == 0) queue.addLast(id)
        }
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            val h = (tallestChild[id] ?: 0) + 1
            height[id] = h
            cost[id] = gates[id].orEmpty().sumOf { g -> Chips[g.chipId]?.nandCost ?: cost[g.chipId] ?: 0 }
            for (p in parents[id].orEmpty()) {
                tallestChild[p] = maxOf(tallestChild[p] ?: 0, h)
                val left = (unresolved[p] ?: 0) - 1
                unresolved[p] = left
                if (left == 0) queue.addLast(p)
            }
        }
        specs =
            byId.values
                .mapNotNull { chip ->
                    height[chip.id]?.takeIf { it <= MAX_DEPTH }?.let { chip.id to chip.toSpec(cost[chip.id] ?: 0) }
                }.toMap()
    }

    operator fun get(id: String): ChipSpec? = Chips[id] ?: specs[id]

    fun custom(id: String): CustomChip? = byId[id]

    fun lookup(io: LevelIo): PinLookup = Chips.lookup(io, ::get)

    /** True when [id] is [target] or contains it at any depth. */
    fun uses(
        id: String,
        target: String,
    ): Boolean {
        val seen = HashSet<String>()

        fun visit(
            c: String,
            depth: Int,
        ): Boolean {
            if (c == target) return true
            if (depth >= MAX_DEPTH) return false
            if (!seen.add(c)) return false
            return byId[c]
                ?.board
                ?.circuit
                ?.nodes
                ?.any { it is Gate && visit(it.chipId, depth + 1) } == true
        }
        return visit(id, 0)
    }

    /** Built-ins only. */
    companion object {
        val Builtin = ChipCatalog()

        /** Matches Flattener's nesting cap. */
        const val MAX_DEPTH = 32
    }
}
