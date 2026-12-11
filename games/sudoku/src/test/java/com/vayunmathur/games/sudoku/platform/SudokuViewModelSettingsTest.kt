package com.vayunmathur.games.sudoku.platform

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameConfig
import com.vayunmathur.games.sudoku.data.SudokuDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SudokuViewModelSettingsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        app
            .getSharedPreferences("sudoku_stats", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        runBlocking { SudokuDataStore(app).setAnswerMode(false) }
        runBlocking { SudokuDataStore(app).setHighlightMistakes(true) }
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun await(
        desc: String,
        cond: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(25)
        }
        assertTrue(cond(), "timed out: $desc")
    }

    private fun startedVm(config: GameConfig): SudokuViewModel {
        val vm = SudokuViewModel(app)
        vm.newGame(config)
        await("game dealt") { vm.uiState.value.game != null }
        return vm
    }

    private fun blank(vm: SudokuViewModel): Int {
        val game = vm.uiState.value.game!!
        return game.givens.indices.first { game.givens[it] == 0 }
    }

    @Test
    fun restoredAnswerModeRejectionStillCountsAgainstNoMistakes() {
        val config = GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true)
        val vm = startedVm(config)
        val cell = blank(vm)
        val game = vm.uiState.value.game!!
        val wrong = (1..game.size.side).first { it != game.solution[cell] }
        vm.selectCell(cell)
        vm.enterDigit(wrong)
        assertEquals(
            2,
            vm.uiState.value.game!!
                .livesRemaining,
            "rejection costs a life",
        )

        vm.saveInProgress()
        await("rejected game saved") {
            runBlocking { SudokuDataStore(app).loadInProgress(config) }?.game?.livesRemaining == 2
        }

        // A fresh ViewModel restores the saved game, as after process death.
        val restored = SudokuViewModel(app)
        restored.ensureGame(config)
        await("game restored") { restored.uiState.value.game != null }
        assertEquals(
            2,
            restored.uiState.value.game!!
                .livesRemaining,
        )

        var guard = 0
        while (guard++ < 100) {
            val current = restored.uiState.value.game!!
            val next = current.blankIndices().firstOrNull() ?: break
            restored.selectCell(next)
            restored.enterDigit(current.solution[next])
        }
        assertTrue(
            restored.uiState.value.game!!
                .isWon,
        )
        await("achievements loaded") { restored.achievementsManager.value != null }
        val manager = assertNotNull(restored.achievementsManager.value)
        val noMistakes =
            runBlocking { manager.getAchievementStatuses().first() }
                .first { it.achievement.id == "no_mistakes" }
        assertFalse(
            noMistakes.isUnlocked,
            "a rejection before save/restore must still deny the no-mistakes achievement",
        )
    }

    @Test
    fun answerModeCorrectDigitPlacesWithoutCostingLife() {
        val vm = startedVm(GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true))
        val cell = blank(vm)
        val correct =
            vm.uiState.value.game!!
                .solution[cell]
        vm.selectCell(cell)
        vm.enterDigit(correct)
        val after = vm.uiState.value.game!!
        assertEquals(correct, after.valueAt(cell))
        assertEquals(3, after.livesRemaining)
        assertNull(vm.uiState.value.rejectedDigit)
    }

    @Test
    fun setAnswerModePersistsAndFlowReflectsItWhenCollected() {
        val vm = SudokuViewModel(app)
        val collector = CoroutineScope(Dispatchers.Unconfined).launch { vm.answerMode.collect {} }
        try {
            assertFalse(vm.answerMode.value)
            vm.setAnswerMode(true)
            await("answerMode flow true") { vm.answerMode.value }
            assertTrue(runBlocking { SudokuDataStore(app).answerMode.first() })
            vm.setAnswerMode(false)
            await("answerMode flow false") { !vm.answerMode.value }
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun setHighlightMistakesPersistsAndFlowReflectsItWhenCollected() {
        val vm = SudokuViewModel(app)
        val collector = CoroutineScope(Dispatchers.Unconfined).launch { vm.highlightMistakes.collect {} }
        try {
            assertTrue(vm.highlightMistakes.value)
            vm.setHighlightMistakes(false)
            await("highlightMistakes flow false") { !vm.highlightMistakes.value }
            assertFalse(runBlocking { SudokuDataStore(app).highlightMistakes.first() })
            vm.setHighlightMistakes(true)
            await("highlightMistakes flow true") { vm.highlightMistakes.value }
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun achievementsManagerIsLoadedFromAssets() {
        val vm = SudokuViewModel(app)
        await("achievements loaded") { vm.achievementsManager.value != null }
        val manager = assertNotNull(vm.achievementsManager.value)
        assertTrue(manager.achievements.any { it.id == "first_win" })
        assertTrue(manager.achievements.any { it.id == "wins_50" })
        vm.dismissAchievementNotification()
        assertNull(manager.newAchievement.value)
    }
}
