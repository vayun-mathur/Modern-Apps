package com.vayunmathur.games.sudoku.platform

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameConfig
import com.vayunmathur.games.sudoku.data.SudokuDataStore
import com.vayunmathur.games.sudoku.data.SudokuStatsRepository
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
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SudokuViewModelTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stats: SudokuStatsRepository get() = SudokuStatsRepository(app)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        app.getSharedPreferences("sudoku_stats", Context.MODE_PRIVATE).edit().clear().commit()
        runBlocking { SudokuDataStore(app).setAnswerMode(false) }
        runBlocking { SudokuDataStore(app).setHighlightMistakes(true) }
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun await(desc: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(25)
        }
        assertTrue(cond(), "timed out: $desc")
    }

    private fun startedVm(config: GameConfig = GameConfig(BoardSize.SIX, Difficulty.EASY)): SudokuViewModel {
        val vm = SudokuViewModel(app)
        vm.newGame(config)
        await("game dealt") { vm.uiState.value.game != null }
        return vm
    }

    private fun blank(vm: SudokuViewModel): Int {
        val game = vm.uiState.value.game!!
        return game.givens.indices.first { game.givens[it] == 0 }
    }

    private fun given(vm: SudokuViewModel): Int {
        val game = vm.uiState.value.game!!
        return game.givens.indices.first { game.givens[it] != 0 }
    }

    @Test
    fun actionsWithNoGameAreNoOps() {
        val vm = SudokuViewModel(app)
        assertNull(vm.uiState.value.game)
        assertFalse(vm.hasActiveGame())
        vm.selectCell(0); vm.enterDigit(1); vm.clearCell(); vm.toggleNotesMode()
        vm.hint(); vm.undo(); vm.restart(); vm.playAgain(); vm.giveUp(); vm.incrementTimer()
        vm.dismissAchievementNotification()
        assertNull(vm.uiState.value.game)
        assertFalse(vm.uiState.value.canUndo)
    }

    @Test
    fun newGameDealsPlayablePuzzleAndRecordsPlayed() {
        val vm = startedVm()
        val state = vm.uiState.value
        val game = assertNotNull(state.game)
        assertFalse(state.generating)
        assertEquals(BoardSize.SIX, game.size)
        assertEquals(Difficulty.EASY, game.difficulty)
        assertEquals(game.solution.size, game.givens.size)
        assertTrue(game.givens.any { it == 0 })
        assertTrue(vm.hasActiveGame())
        assertEquals(1, stats.getStats(BoardSize.SIX, Difficulty.EASY).gamesPlayed)
        assertEquals(1, vm.getStats(GameConfig(BoardSize.SIX, Difficulty.EASY)).gamesPlayed)
        assertEquals(1, vm.getSizeStats(BoardSize.SIX).gamesPlayed)
    }

    @Test
    fun selectCellKeepsSelectionAndDigitPlacementEraseAndUndo() {
        val vm = startedVm()
        val cell = blank(vm)
        val game = vm.uiState.value.game!!
        val correct = game.solution[cell]

        vm.selectCell(cell)
        assertEquals(cell, vm.uiState.value.game!!.selected)
        vm.selectCell(cell)
        assertEquals(cell, vm.uiState.value.game!!.selected, "re-tapping keeps the selection")

        vm.enterDigit(correct)
        var after = vm.uiState.value.game!!
        assertEquals(correct, after.valueAt(cell))
        assertEquals(1, after.moveCount)
        assertTrue(vm.uiState.value.canUndo)

        // Re-tapping the shown digit erases it.
        vm.enterDigit(correct)
        after = vm.uiState.value.game!!
        assertEquals(0, after.valueAt(cell))
        assertEquals(2, after.moveCount)

        vm.enterDigit(correct)
        vm.undo()
        after = vm.uiState.value.game!!
        assertEquals(0, after.valueAt(cell), "undo restores the pre-placement board")
        assertTrue(after.usedUndo)
        assertTrue(vm.uiState.value.canUndo, "earlier snapshots remain")

        // Given cells cannot be selected for writing or cleared.
        val givenCell = given(vm)
        vm.selectCell(givenCell)
        val before = vm.uiState.value.game!!
        vm.enterDigit((before.solution[givenCell] % before.size.side) + 1)
        vm.clearCell()
        assertEquals(before.entries, vm.uiState.value.game!!.entries)
    }

    @Test
    fun notesModeTogglesPencilMarksAndClearCellClearsEntryAndNotes() {
        val vm = startedVm()
        val cell = blank(vm)
        val game = vm.uiState.value.game!!
        vm.selectCell(cell)
        vm.toggleNotesMode()
        assertTrue(vm.uiState.value.game!!.notesMode)
        vm.enterDigit(2)
        var after = vm.uiState.value.game!!
        assertEquals(1 shl 1, after.notes[cell])
        assertEquals(0, after.valueAt(cell))
        vm.enterDigit(2)
        assertEquals(0, vm.uiState.value.game!!.notes[cell], "second note tap toggles the mark off")
        vm.enterDigit(3)
        vm.toggleNotesMode()
        assertFalse(vm.uiState.value.game!!.notesMode)
        vm.clearCell()
        after = vm.uiState.value.game!!
        assertEquals(0, after.notes[cell])
        assertEquals(0, after.valueAt(cell))
        // Clearing with nothing selected is a no-op (selection is still cell, clear again harmless).
        vm.selectCell(cell)
        val snapshot = vm.uiState.value.game!!
        vm.clearCell()
        assertEquals(snapshot.moveCount, vm.uiState.value.game!!.moveCount)
    }

    @Test
    fun clearingAnAlreadyEmptyCellIsANoOp() {
        val vm = startedVm()
        val cell = blank(vm)
        vm.selectCell(cell)
        vm.clearCell()
        val after = vm.uiState.value.game!!
        assertEquals(0, after.moveCount, "erasing nothing is not a move")
        assertFalse(vm.uiState.value.canUndo, "and leaves no phantom undo step")
    }

    @Test
    fun placingADigitRemovesItFromPeerNotesOnly() {
        val vm = startedVm()
        val game = vm.uiState.value.game!!
        val side = game.size.side
        // Three blanks: one to fill, one sharing its row, one sharing neither row,
        // column nor box with it.
        val blanks = game.blankIndices()
        val target = blanks.first()
        val row = target / side
        val col = target % side
        val peer = blanks.first {
            it != target && it / side == row
        }
        val stranger = blanks.first {
            it / side != row && it % side != col && game.size.boxOf(it) != game.size.boxOf(target)
        }
        val digit = game.solution[target]
        val bit = 1 shl (digit - 1)

        vm.toggleNotesMode()
        vm.selectCell(peer); vm.enterDigit(digit)
        vm.selectCell(stranger); vm.enterDigit(digit)
        assertTrue(vm.uiState.value.game!!.notes[peer] and bit != 0)
        assertTrue(vm.uiState.value.game!!.notes[stranger] and bit != 0)

        vm.toggleNotesMode()
        vm.selectCell(target)
        vm.enterDigit(digit)
        val after = vm.uiState.value.game!!
        assertEquals(digit, after.valueAt(target))
        assertEquals(0, after.notes[peer] and bit, "a placed digit is no longer a peer candidate")
        assertTrue(after.notes[stranger] and bit != 0, "unrelated cells keep their marks")

        // Undo restores the marks the placement swept away.
        vm.undo()
        assertTrue(vm.uiState.value.game!!.notes[peer] and bit != 0)
    }

    @Test
    fun notesTapOnFilledCellKeepsTheEntry() {
        val vm = startedVm()
        val cell = blank(vm)
        val correct = vm.uiState.value.game!!.solution[cell]
        vm.selectCell(cell)
        vm.enterDigit(correct)
        vm.toggleNotesMode()
        val other = (1..vm.uiState.value.game!!.size.side).first { it != correct }
        vm.enterDigit(other)
        val after = vm.uiState.value.game!!
        assertEquals(correct, after.valueAt(cell), "pencilling over an entry must not erase it")
        assertEquals(0, after.notes[cell], "and no mark is written over it either")
    }

    @Test
    fun hintCorrectsWrongEntryFirstThenFillsSelectedBlank() {
        val vm = startedVm()
        val cell = blank(vm)
        val game = vm.uiState.value.game!!
        val wrong = (1..game.size.side).first { it != game.solution[cell] }
        vm.selectCell(cell)
        vm.enterDigit(wrong)
        assertTrue(vm.uiState.value.game!!.isWrong(cell))

        vm.hint()
        var after = vm.uiState.value.game!!
        assertEquals(game.solution[cell], after.valueAt(cell), "hint fixes the wrong cell first")
        assertEquals(1, after.hintsUsed)
        assertEquals(cell, after.selected)

        // Fill everything except one blank via hints targeted at selection, then final hint wins.
        var guard = 0
        while (!vm.uiState.value.game!!.isComplete && guard++ < 100) {
            val next = vm.uiState.value.game!!.blankIndices().firstOrNull() ?: break
            vm.selectCell(next)
            vm.hint()
        }
        after = vm.uiState.value.game!!
        assertTrue(after.isComplete)
        assertTrue(after.isWon)
        val hints = after.hintsUsed
        vm.hint()
        assertEquals(hints, vm.uiState.value.game!!.hintsUsed, "hint after win is a no-op")
    }

    @Test
    fun hintWithoutSelectionFillsFirstBlank() {
        val vm = startedVm()
        val firstBlank = blank(vm)
        vm.hint()
        val game = vm.uiState.value.game!!
        assertEquals(game.solution[firstBlank], game.valueAt(firstBlank))
        assertEquals(firstBlank, game.selected)
        assertEquals(1, game.hintsUsed)
    }

    @Test
    fun timerIncrementsAndRestartResetsProgressButKeepsPuzzle() {
        val vm = startedVm()
        val cell = blank(vm)
        val original = vm.uiState.value.game!!
        vm.selectCell(cell)
        vm.enterDigit(original.solution[cell])
        val beforeTicks = vm.uiState.value.game!!
        vm.incrementTimer(); vm.incrementTimer()
        assertEquals(2, vm.elapsedSeconds.value)
        assertSame(beforeTicks, vm.uiState.value.game!!, "a tick must not hand the grid a new state")

        vm.restart()
        val after = vm.uiState.value.game!!
        assertEquals(original.givens, after.givens)
        assertEquals(original.solution, after.solution)
        assertEquals(List(after.size.cellCount) { 0 }, after.entries)
        assertEquals(0, after.moveCount)
        assertEquals(0, vm.elapsedSeconds.value)
        assertEquals(0, after.hintsUsed)
        assertEquals(-1, after.selected)
        assertFalse(after.isWon)
        assertFalse(vm.uiState.value.canUndo)
        assertTrue(vm.hasActiveGame())
    }

    @Test
    fun giveUpClearsGameAndBreaksStreak() {
        stats.recordGameWon(BoardSize.SIX, Difficulty.EASY, 60)
        assertEquals(1, stats.getStats(BoardSize.SIX, Difficulty.EASY).currentWinStreak)
        val vm = startedVm()
        vm.giveUp()
        assertNull(vm.uiState.value.game)
        assertFalse(vm.hasActiveGame())
        assertEquals(0, stats.getStats(BoardSize.SIX, Difficulty.EASY).currentWinStreak)
    }

    @Test
    fun completingBoardWinsRecordsStatsAndStopsTimer() {
        val vm = startedVm()
        vm.incrementTimer()
        var guard = 0
        while (guard++ < 100) {
            val game = vm.uiState.value.game!!
            val next = game.blankIndices().firstOrNull() ?: break
            vm.selectCell(next)
            vm.enterDigit(game.solution[next])
        }
        val won = vm.uiState.value.game!!
        assertTrue(won.isComplete)
        assertTrue(won.isWon)
        assertEquals(-1, won.selected)
        assertFalse(vm.hasActiveGame())
        assertEquals(1, stats.getStats(BoardSize.SIX, Difficulty.EASY).gamesWon)
        val elapsed = vm.elapsedSeconds.value
        assertEquals(1, elapsed)
        vm.incrementTimer()
        assertEquals(elapsed, vm.elapsedSeconds.value, "timer stops after win")
        // Further digits are ignored on a won game.
        vm.selectCell(0)
        val entries = vm.uiState.value.game!!.entries
        vm.enterDigit(1)
        assertEquals(entries, vm.uiState.value.game!!.entries)
    }

    @Test
    fun undoIsANoOpOnceTheGameIsWon() {
        val vm = startedVm()
        var guard = 0
        while (guard++ < 100) {
            val game = vm.uiState.value.game!!
            val next = game.blankIndices().firstOrNull() ?: break
            vm.selectCell(next)
            vm.enterDigit(game.solution[next])
        }
        val won = vm.uiState.value.game!!
        assertTrue(won.isWon)
        assertTrue(vm.uiState.value.canUndo, "history is still there; undo must refuse it")

        vm.undo()
        val after = vm.uiState.value.game!!
        assertEquals(won.entries, after.entries, "undo cannot reopen a solved grid")
        assertTrue(after.isComplete)
        assertFalse(after.usedUndo)
    }

    @Test
    fun undoIsANoOpOnceAnswerModeRunsOutOfLives() {
        val vm = startedVm(GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true))
        val first = blank(vm)
        vm.selectCell(first)
        vm.enterDigit(vm.uiState.value.game!!.solution[first])
        // A correct placement first, so there is history that undo would otherwise pop.
        assertTrue(vm.uiState.value.canUndo)
        val game = vm.uiState.value.game!!
        val second = game.blankIndices().first()
        val wrong = (1..game.size.side).first { it != game.solution[second] }
        vm.selectCell(second)
        repeat(3) { vm.enterDigit(wrong) }
        val over = vm.uiState.value.game!!
        assertTrue(over.isGameOver)

        vm.undo()
        assertEquals(over.entries, vm.uiState.value.game!!.entries, "undo cannot revive a lost board")
    }

    @Test
    fun replayingASolvedPuzzleDoesNotRecordASecondWin() {
        val vm = startedVm()
        fun solve() {
            var guard = 0
            while (guard++ < 100) {
                val game = vm.uiState.value.game!!
                val next = game.blankIndices().firstOrNull() ?: break
                vm.selectCell(next)
                vm.enterDigit(game.solution[next])
            }
            assertTrue(vm.uiState.value.game!!.isWon)
        }
        solve()
        assertEquals(1, stats.getStats(BoardSize.SIX, Difficulty.EASY).gamesWon)

        // A restart keeps the same puzzle; solving it again shows the win but must
        // not count it twice.
        vm.restart()
        solve()
        val statsAfter = stats.getStats(BoardSize.SIX, Difficulty.EASY)
        assertEquals(1, statsAfter.gamesWon, "the same puzzle records one win")
        assertEquals(1, statsAfter.currentWinStreak)
    }

    @Test
    fun playAgainDealsANewPuzzleWithTheSameSettingsAndItsWinCounts() {
        val vm = startedVm(GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true))
        fun solve() {
            var guard = 0
            while (guard++ < 100) {
                val game = vm.uiState.value.game!!
                val next = game.blankIndices().firstOrNull() ?: break
                vm.selectCell(next)
                vm.enterDigit(game.solution[next])
            }
            assertTrue(vm.uiState.value.game!!.isWon)
        }
        solve()
        val first = vm.uiState.value.game!!

        vm.playAgain()
        await("next puzzle dealt") { vm.uiState.value.game != null }
        val next = vm.uiState.value.game!!
        assertEquals(first.size, next.size)
        assertEquals(first.difficulty, next.difficulty)
        assertTrue(next.answerMode, "keeps the finished game's answer mode")
        assertFalse(next.isWon)
        assertEquals(List(next.size.cellCount) { 0 }, next.entries)
        assertEquals(2, stats.getStats(BoardSize.SIX, Difficulty.EASY).gamesPlayed)

        solve()
        val statsAfter = stats.getStats(BoardSize.SIX, Difficulty.EASY)
        assertEquals(2, statsAfter.gamesWon, "the replayed game's win is recorded")
        assertEquals(2, statsAfter.currentWinStreak)
    }

    @Test
    fun answerModeRejectsWrongDigitsCostsLivesAndEndsGame() {
        stats.recordGameWon(BoardSize.SIX, Difficulty.EASY, 60)
        val vm = startedVm(GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true))
        val cell = blank(vm)
        val game = vm.uiState.value.game!!
        assertTrue(game.answerMode)
        assertEquals(3, game.livesRemaining)
        val wrong = (1..game.size.side).first { it != game.solution[cell] }
        vm.selectCell(cell)

        vm.enterDigit(wrong)
        var after = vm.uiState.value.game!!
        assertEquals(0, after.valueAt(cell), "rejected digit is never placed")
        assertEquals(2, after.livesRemaining)
        assertEquals(wrong, vm.uiState.value.rejectedDigit?.digit)
        assertEquals(1L, vm.uiState.value.rejectedDigit?.attempt)
        assertFalse(vm.uiState.value.canUndo, "rejection pushes no undo history")

        vm.enterDigit(wrong)
        assertEquals(2L, vm.uiState.value.rejectedDigit?.attempt, "repeat rejection gets a new attempt")
        vm.enterDigit(wrong)
        after = vm.uiState.value.game!!
        assertEquals(0, after.livesRemaining)
        assertTrue(after.isGameOver)
        assertEquals(0, stats.getStats(BoardSize.SIX, Difficulty.EASY).currentWinStreak,
            "losing the last life records a loss")
        vm.incrementTimer()
        assertEquals(0, vm.elapsedSeconds.value)

        // Correct digits still place in answer mode (before game over this is the path); after
        // game over input is ignored, verified by unchanged entries.
        val entries = after.entries
        vm.enterDigit(after.solution[cell])
        assertEquals(entries, vm.uiState.value.game!!.entries)

        vm.restart()
        val restarted = vm.uiState.value.game!!
        assertEquals(3, restarted.livesRemaining, "restart refills lives")
        assertFalse(restarted.isGameOver)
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
        assertEquals(2, vm.uiState.value.game!!.livesRemaining, "rejection costs a life")

        vm.saveInProgress()
        await("rejected game saved") {
            runBlocking { SudokuDataStore(app).loadInProgress(config) }?.game?.livesRemaining == 2
        }

        // A fresh ViewModel restores the saved game, as after process death.
        val restored = SudokuViewModel(app)
        restored.ensureGame(config)
        await("game restored") { restored.uiState.value.game != null }
        assertEquals(2, restored.uiState.value.game!!.livesRemaining)

        var guard = 0
        while (guard++ < 100) {
            val current = restored.uiState.value.game!!
            val next = current.blankIndices().firstOrNull() ?: break
            restored.selectCell(next)
            restored.enterDigit(current.solution[next])
        }
        assertTrue(restored.uiState.value.game!!.isWon)
        val noMistakes = runBlocking { restored.achievementsManager.getAchievementStatuses().first() }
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
        val correct = vm.uiState.value.game!!.solution[cell]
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
        assertTrue(vm.achievementsManager.achievements.any { it.id == "first_win" })
        assertTrue(vm.achievementsManager.achievements.any { it.id == "wins_50" })
        vm.dismissAchievementNotification()
        assertNull(vm.achievementsManager.newAchievement.value)
    }
}
