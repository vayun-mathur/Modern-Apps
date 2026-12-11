package com.vayunmathur.games.sudoku.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameConfig
import com.vayunmathur.games.sudoku.data.SudokuStatsRepository
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SudokuGameOverStateTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun gameOverBoardIsNotActiveAndGiveUpDoesNotDoubleRecordLoss() {
        val vm = SudokuViewModel(app)
        val config = GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true)
        vm.newGame(config)
        awaitWithMainIdle("game generated") { vm.uiState.value.game != null }

        val game = vm.uiState.value.game!!
        val blank = game.blankIndices().first()
        val wrongDigit = (1..game.size.side).first { it != game.solution[blank] }
        vm.selectCell(blank)
        repeat(3) { vm.enterDigit(wrongDigit) }

        assertTrue(
            vm.uiState.value.game!!
                .isGameOver,
        )
        assertFalse(vm.hasActiveGame(), "a lost answer-mode game must not report as active")

        val stats = SudokuStatsRepository(app)
        // Simulate a streak established elsewhere to prove giveUp on an already-lost game does not
        // invoke recordGameLost again.
        stats.recordGameWon(config.size, config.difficulty, 10)
        val streakBefore = stats.getStats(config.size, config.difficulty).currentWinStreak
        assertEquals(1, streakBefore)

        vm.giveUp()
        assertEquals(
            streakBefore,
            stats.getStats(config.size, config.difficulty).currentWinStreak,
            "giveUp on an already game-over board must not record a second loss",
        )
    }
}
