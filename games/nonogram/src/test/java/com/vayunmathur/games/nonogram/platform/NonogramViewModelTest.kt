package com.vayunmathur.games.nonogram.platform

import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.MarkMode
import com.vayunmathur.games.nonogram.data.NonogramDataStore
import com.vayunmathur.games.nonogram.data.STARTING_HEARTS
import com.vayunmathur.games.nonogram.data.StoredBoard
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class NonogramViewModelTest : NonogramViewModelTestBase() {
    @Test fun loadsCasualPuzzleAndDefaults() {
        val vm = loadedVm()
        val s = vm.uiState.value
        assertEquals(GameMode.CASUAL, s.mode)
        assertEquals(1, s.level)
        assertEquals(MarkMode.FILL, s.markMode)
        val g = assertNotNull(s.game)
        assertEquals(5, g.size)
        assertEquals(STARTING_HEARTS, g.hearts)
        assertFalse(g.isWon)
        awaitFlow("achievements loaded", vm.achievementsManager) { it != null }
        assertNotNull(vm.achievementsManager.value)
        assertEquals(NonogramViewModel.DAILY_KEY_PREFIX, "nonogram_daily")
        vm.dismissAchievementNotification()
    }

    @Test fun tapCorrectFillsWrongCostsHeartCrossModeNotesFree() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val correct =
            g.puzzle.solution.indices
                .first { g.puzzle.solution[it] }
        val wrong =
            g.puzzle.solution.indices
                .first { !g.puzzle.solution[it] }
        vm.tapCell(correct)
        awaitState("fill lands", vm) { it.game?.filled?.contains(correct) == true }
        vm.tapCell(correct) // locked: no-op
        vm.tapCell(wrong)
        awaitState("heart spent", vm) { it.game?.hearts == STARTING_HEARTS - 1 }
        assertTrue(
            vm.uiState.value.game!!
                .revealedBlanks
                .contains(wrong),
        )
        // Cross mode: tap only notes, even on a picture cell, never costs.
        vm.setMarkMode(MarkMode.CROSS)
        awaitState("cross mode", vm) { it.markMode == MarkMode.CROSS }
        val noteCell =
            vm.uiState.value.game!!.puzzle.solution.indices.first {
                vm.uiState.value.game!!
                    .puzzle.solution[it] &&
                    it !in
                    vm.uiState.value.game!!
                        .filled
            }
        vm.tapCell(noteCell)
        awaitState("note placed", vm) { it.game?.crossed?.contains(noteCell) == true }
        assertEquals(
            STARTING_HEARTS - 1,
            vm.uiState.value.game!!
                .hearts,
        )
        vm.tapCell(noteCell)
        awaitState("note removed", vm) { it.game?.crossed?.contains(noteCell) == false }
        // Long-press in cross mode performs the fill action.
        vm.crossCell(noteCell)
        awaitState("long press fills", vm) { it.game?.filled?.contains(noteCell) == true }
    }

    @Test fun restoredImpossibleMarksAreDroppedInsteadOfSoftLockingTheBoard() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val answer =
            g.puzzle.solution.indices
                .filter { g.puzzle.solution[it] }
                .toSet()
        val blank =
            g.puzzle.solution.indices
                .first { !g.puzzle.solution[it] }
        // Marks no legitimate game can produce arrive via a corrupt or
        // backup-restored store: a fill on a blank cell (real guesses only
        // fill picture cells) sitting beside the complete picture, and a
        // revealed blank on a picture cell (real mistakes only reveal
        // blanks). Both are locked, so keeping either makes the board
        // unwinnable with no in-game way to remove it.
        val store =
            com.vayunmathur.games.nonogram.data
                .NonogramDataStore(app)
        blocking {
            store.saveBoard(
                StoredBoard(
                    filled = answer + blank,
                    revealed = setOf(answer.first()),
                    hearts = STARTING_HEARTS,
                ),
                daily = false,
                level = 1,
                day = 0L,
            )
        }
        awaitState("restored board lands", vm) { it.game?.filled?.contains(answer.first()) == true }
        val restored = vm.uiState.value.game!!
        assertFalse(blank in restored.filled, "a fill outside the picture must be dropped on load")
        assertFalse(
            answer.first() in restored.revealedBlanks,
            "a revealed blank on a picture cell must be dropped on load",
        )
        assertTrue(restored.isWon, "the five correct fills that remain must win the board")
    }

    @Test fun movesUpdateTheBoardBeforeAnyWriteLands() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val correct =
            g.puzzle.solution.indices
                .first { g.puzzle.solution[it] }
        // No await: the board on screen changes in the same call as the tap.
        vm.tapCell(correct)
        assertTrue(
            correct in
                vm.uiState.value.game!!
                    .filled,
            "fill must show before DataStore echoes it",
        )
        vm.setMarkMode(MarkMode.CROSS)
        assertEquals(MarkMode.CROSS, vm.uiState.value.markMode, "mode switch applies at once")
        val note =
            g.puzzle.solution.indices
                .first { it != correct }
        vm.tapCell(note)
        assertTrue(
            note in
                vm.uiState.value.game!!
                    .crossed,
        )
        vm.tapCell(note)
        assertFalse(
            note in
                vm.uiState.value.game!!
                    .crossed,
            "second quick tap must clear the X, not add it again",
        )
        // And the store catches up to what is on screen.
        awaitStore("persisted") {
            combine(vm.dataStore.filledCells, vm.dataStore.crossedCells) { f, c -> f to c }
                .first { (f, c) -> f == setOf(correct) && c.isEmpty() }
        }
        assertTrue(
            correct in
                vm.uiState.value.game!!
                    .filled,
        )
        assertFalse(
            note in
                vm.uiState.value.game!!
                    .crossed,
        )
    }

    @Test fun rapidMovesAllPersistInOrder() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val picture =
            g.puzzle.solution.indices
                .filter { g.puzzle.solution[it] }
        val target = picture.take(picture.size - 1)
        for (i in target) vm.tapCell(i)
        assertEquals(
            target.toSet(),
            vm.uiState.value.game!!
                .filled,
        )
        awaitStore("last snapshot wins") { vm.dataStore.filledCells.first { it == target.toSet() } }
        // A fresh ViewModel (a relaunch) loads exactly what was played.
        val again = track(NonogramViewModel(app))
        awaitState("reload", again) { it.game?.filled == target.toSet() }
    }

    @Test fun dragStrokeFillsALineAndChargesOneHeartForAMistake() {
        // A 10x10 board, so the generated picture has a row with a blank between fills
        // (the 5x5 tutorial picture is a plus, which has none).
        val vm = loadedVm(level = 9)
        val g = vm.uiState.value.game!!
        val n = g.size
        // Pick a row with a blank between picture cells, and drag across the whole row. The
        // blank must sit before the row's last picture cell: a blank after the final fill is
        // auto-crossed by that fill (the row's clues are complete), so the stroke rightly
        // protects it instead of charging a heart for it.
        val row =
            (0 until n).first { r ->
                val line = (0 until n).map { g.puzzle.solution[r * n + it] }
                val firstTrue = line.indexOf(true)
                val lastTrue = line.lastIndexOf(true)
                firstTrue >= 0 && lastTrue > firstTrue && (firstTrue..lastTrue).any { !line[it] }
            }
        val line = (0 until n).map { row * n + it }
        val firstPicture = line.first { g.puzzle.solution[it] }
        vm.beginStroke(firstPicture, alternate = false)
        for (i in line.filter { it > firstPicture }) vm.extendStroke(i)
        vm.endStroke()
        val after = vm.uiState.value.game!!
        val firstWrong = line.first { it > firstPicture && !g.puzzle.solution[it] }
        assertEquals(line.filter { it in firstPicture until firstWrong }.toSet(), after.filled)
        assertEquals(setOf(firstWrong), after.revealedBlanks)
        assertEquals(STARTING_HEARTS - 1, after.hearts, "a stroke costs at most one heart")
    }

    @Test fun longPressStrokeUsesTheOtherMark() {
        val vm = loadedVm()
        val n =
            vm.uiState.value.game!!
                .size
        vm.beginStroke(0, alternate = true)
        vm.extendStroke(n - 1)
        vm.endStroke()
        // Fill mode + long press = a cross stroke: the whole first row is crossed, for free.
        assertEquals(
            (0 until n).toSet(),
            vm.uiState.value.game!!
                .crossed,
        )
        assertEquals(
            STARTING_HEARTS,
            vm.uiState.value.game!!
                .hearts,
        )
    }

    @Test fun undoRevertsTheLastStrokeWithoutRefundingHearts() {
        val vm = loadedVm()
        assertFalse(vm.uiState.value.canUndo)
        val g = vm.uiState.value.game!!
        val correct =
            g.puzzle.solution.indices
                .first { g.puzzle.solution[it] }
        val wrong =
            g.puzzle.solution.indices
                .first { !g.puzzle.solution[it] }
        vm.tapCell(correct)
        assertTrue(vm.uiState.value.canUndo)
        vm.tapCell(wrong) // only reveals: nothing for undo to give back, so not pushed
        assertEquals(
            STARTING_HEARTS - 1,
            vm.uiState.value.game!!
                .hearts,
        )
        vm.undo()
        val s = vm.uiState.value.game!!
        assertFalse(correct in s.filled, "the fill is undone")
        assertTrue(wrong in s.revealedBlanks, "the revealed mistake stays")
        assertEquals(STARTING_HEARTS - 1, s.hearts, "undo never refunds a heart")
        assertFalse(vm.uiState.value.canUndo)
        vm.undo() // empty: no-op
        assertEquals(s, vm.uiState.value.game)
        // Undo is persisted like any move: suspend on the store flow
        // until the empty board is the emitted terminal state.
        awaitStore("undo persisted") { vm.dataStore.filledCells.first { it.isEmpty() } }
        // Restart wipes the history.
        vm.crossCell(correct)
        assertTrue(vm.uiState.value.canUndo)
        vm.restartLevel()
        assertFalse(vm.uiState.value.canUndo)
    }

    @Test fun undoAfterRevealOnCrossedCellRevertsPreviousFillInOnePress() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val correct =
            g.puzzle.solution.indices
                .first { g.puzzle.solution[it] }
        val wrong =
            g.puzzle.solution.indices
                .first { !g.puzzle.solution[it] }
        vm.tapCell(correct)
        awaitState("fill lands", vm) { it.game?.filled?.contains(correct) == true }
        // Note the blank, then fill-tap it: the guess reveals it, spends a
        // heart and drops the note as it settles the cell.
        vm.crossCell(wrong)
        awaitState("note placed", vm) { it.game?.crossed?.contains(wrong) == true }
        vm.tapCell(wrong)
        awaitState("reveal lands", vm) { it.game?.hearts == STARTING_HEARTS - 1 }
        assertTrue(
            vm.uiState.value.game!!
                .revealedBlanks
                .contains(wrong),
        )
        assertFalse(
            vm.uiState.value.game!!
                .crossed
                .contains(wrong),
        )
        // One press must reach the fill: the reveal stroke restores nothing,
        // and the note it destroyed cannot be restored either, so neither may
        // eat the press.
        vm.undo()
        val s = vm.uiState.value.game!!
        assertFalse(correct in s.filled, "one Undo press must revert the fill")
        assertTrue(wrong in s.revealedBlanks, "the revealed mistake stays")
        assertEquals(STARTING_HEARTS - 1, s.hearts, "undo never refunds a heart")
        assertFalse(vm.uiState.value.canUndo)
    }

    @Test fun undoIsNotOfferedWhenOnlyARevealedNoteCouldBeTakenBack() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val wrong =
            g.puzzle.solution.indices
                .first { !g.puzzle.solution[it] }
        vm.crossCell(wrong)
        assertTrue(vm.uiState.value.canUndo, "the note can still be taken back here")
        // Revealing the noted cell settles it: the note is gone for good, so
        // there is nothing left for Undo to offer.
        vm.tapCell(wrong)
        assertTrue(
            vm.uiState.value.game!!
                .revealedBlanks
                .contains(wrong),
        )
        assertFalse(
            vm.uiState.value.canUndo,
            "a stroke whose only mark was destroyed by a reveal offers no undo",
        )
        vm.undo() // no-op: the board is exactly as the reveal left it
        assertEquals(
            STARTING_HEARTS - 1,
            vm.uiState.value.game!!
                .hearts,
        )
        assertTrue(
            vm.uiState.value.game!!
                .revealedBlanks
                .contains(wrong),
        )
    }

    @Test fun longPressInFillModeNotesAndRestartClears() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val cell =
            g.puzzle.solution.indices
                .first { !g.puzzle.solution[it] }
        vm.crossCell(cell)
        awaitState("long-press note", vm) { it.game?.crossed?.contains(cell) == true }
        assertEquals(
            STARTING_HEARTS,
            vm.uiState.value.game!!
                .hearts,
        )
        vm.restartLevel()
        awaitState("restart clears", vm) { it.game?.crossed?.isEmpty() == true }
    }
}
