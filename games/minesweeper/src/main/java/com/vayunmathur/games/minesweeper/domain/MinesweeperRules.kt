package com.vayunmathur.games.minesweeper.domain

import com.vayunmathur.games.minesweeper.data.GameOutcome
import com.vayunmathur.games.minesweeper.data.MinesweeperGameState

/**
 * The rules, as pure functions on a state.
 *
 * Kept out of the ViewModel so the cascade and chord logic — the two things most likely to be
 * subtly wrong — can be unit tested without an Android dependency.
 */
object MinesweeperRules {
    /**
     * Reveals [index] and, when it sees no mines, everything reachable from it.
     *
     * Flagged cells are skipped: the player has asserted a mine there, and opening it from a cascade
     * would throw away that judgement (and usually end the game). Revealing a mine loses.
     */
    fun reveal(
        state: MinesweeperGameState,
        index: Int,
    ): MinesweeperGameState {
        if (!canReveal(state, index)) return state

        if (state.mines[index]) {
            return state.copy(
                revealed = state.revealed.replacing(index, true),
                outcome = GameOutcome.LOST,
                explodedAt = index,
            )
        }

        val revealed = state.revealed.toMutableList()
        // Iterative flood fill; a recursive one overflows the stack on a large open field.
        // `visited` is tracked apart from `revealed`: the flood must still spread
        // through a zero an earlier dig opened, because a neighbour that was
        // flagged at that time and has since been unflagged is reachable only
        // through it. Treating every revealed neighbour as a dead end stranded
        // such cells — covered, unflagged, and opened by no later cascade.
        val visited = mutableSetOf(index)
        val queue = ArrayDeque<Int>()
        queue.addLast(index)
        revealed[index] = true
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (state.neighbourCounts[current] != 0) continue
            for (neighbour in state.neighbours(current)) {
                if (neighbour in visited || state.flagged[neighbour]) continue
                visited.add(neighbour)
                revealed[neighbour] = true
                if (state.neighbourCounts[neighbour] == 0) queue.addLast(neighbour)
            }
        }

        return state.copy(revealed = revealed).settleIfCleared()
    }

    /**
     * Cycles the flag on [index].
     *
     * Only unrevealed cells can be flagged; a revealed cell's state is already known, so flagging it
     * would be meaningless and would corrupt the remaining-mines count.
     */
    fun toggleFlag(
        state: MinesweeperGameState,
        index: Int,
    ): MinesweeperGameState {
        if (state.isOver || index !in 0 until state.cellCount || state.revealed[index]) return state
        return state.copy(flagged = state.flagged.replacing(index, !state.flagged[index]))
    }

    /**
     * Opens every unflagged neighbour of an already-revealed number, but only once exactly that many
     * flags surround it.
     *
     * This is the standard chord. It deliberately trusts the player's flags: if one is wrong the
     * chord uncovers a mine and the game is lost, which is the accepted risk that makes it a
     * meaningful shortcut rather than a free action.
     */
    fun chord(
        state: MinesweeperGameState,
        index: Int,
    ): MinesweeperGameState {
        if (state.isOver || index !in 0 until state.cellCount || !state.revealed[index]) return state
        val count = state.neighbourCounts[index]
        if (count == 0) return state

        val neighbours = state.neighbours(index)
        if (neighbours.count { state.flagged[it] } != count) return state

        var next = state
        for (neighbour in neighbours) {
            if (next.isOver) break
            if (!next.revealed[neighbour] && !next.flagged[neighbour]) {
                next = reveal(next, neighbour)
            }
        }
        return next.settleIfCleared()
    }

    private fun canReveal(
        state: MinesweeperGameState,
        index: Int,
    ): Boolean {
        if (state.isOver || index !in 0 until state.cellCount) return false
        return !state.revealed[index] && !state.flagged[index]
    }

    /**
     * Marks a win once every safe cell is open.
     *
     * Remaining mines are flagged for the player rather than left blank, so the finished board reads
     * as complete and the flag counter lands on zero.
     */
    private fun MinesweeperGameState.settleIfCleared(): MinesweeperGameState {
        if (isOver || !isCleared) return this
        return copy(
            outcome = GameOutcome.WON,
            flagged = List(cellCount) { mines[it] },
        )
    }
}

/** [this] with [index] replaced by [value]. */
internal fun <T> List<T>.replacing(
    index: Int,
    value: T,
): List<T> = toMutableList().also { it[index] = value }
