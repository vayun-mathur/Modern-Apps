package com.vayunmathur.games.minesweeper.domain

import com.vayunmathur.games.minesweeper.data.MinesweeperGameState
import kotlin.test.Test
import kotlin.test.assertSame

class MinesweeperRulesBoundsTest {
    @Test
    fun outOfBoundsIndicesAreIgnoredWithoutCrashing() {
        val state = MinesweeperGameState.of(cols = 4, rows = 4, mineCount = 2).copy(started = true)
        for (bad in listOf(-1, -100, 16, 999)) {
            assertSame(state, MinesweeperRules.reveal(state, bad))
            assertSame(state, MinesweeperRules.toggleFlag(state, bad))
            assertSame(state, MinesweeperRules.chord(state, bad))
        }
    }
}
