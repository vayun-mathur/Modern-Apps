package com.vayunmathur.games.nonogram.platform

import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.MarkMode
import com.vayunmathur.games.nonogram.domain.NonogramClues
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class NonogramViewModelProgressionTest : NonogramViewModelTestBase() {
    @Test
    fun nextLevelIgnoresAnUnsolvedBoard() {
        val vm = loadedVm()
        vm.nextLevel()
        assertEquals(1, vm.uiState.value.level, "Next only exists on a solved board")
        assertEquals(1, blocking { vm.dataStore.currentLevel.first() })
    }

    @Test
    fun doubleTappingNextAdvancesExactlyOneLevel() {
        val vm = loadedVm()
        winBoard(vm)
        vm.nextLevel()
        vm.nextLevel()
        awaitState("level 2 loaded", vm) {
            it.game?.level == 2 && !it.generating
        }
        vm.nextLevel()
        assertEquals(2, blocking { vm.dataStore.currentLevel.first() })
        assertEquals(2, vm.uiState.value.level)
    }

    @Test
    fun nextLevelAdvancesAndDailyModeLoads() {
        val vm = loadedVm()
        winBoard(vm)
        vm.nextLevel()
        awaitState("level 2", vm) { it.level == 2 && it.game != null && !it.generating }
        vm.setGameMode(GameMode.DAILY)
        awaitState("daily loads", vm) { it.mode == GameMode.DAILY && it.game?.size == 10 }
        vm.nextLevel()
        assertEquals(GameMode.DAILY, vm.uiState.value.mode)
        vm.setGameMode(GameMode.CASUAL)
        awaitState("back to casual", vm) { it.mode == GameMode.CASUAL && it.game != null }
    }

    @Test
    fun winningBoardRecordsCompletionOnce() {
        val vm = loadedVm(level = 7)
        val before = blocking { vm.dataStore.puzzlesCompleted.first() }
        val g = vm.uiState.value.game!!
        for (i in g.puzzle.solution.indices
            .filter { g.puzzle.solution[it] }) {
            vm.tapCell(i)
        }
        awaitState("won", vm) { it.game?.isWon == true }
        awaitStore("completion recorded") { vm.dataStore.puzzlesCompleted.first { it == before + 1 } }
        val hearts =
            vm.uiState.value.game!!
                .hearts
        vm.tapCell(
            g.puzzle.solution.indices
                .first { !g.puzzle.solution[it] },
        )
        assertEquals(
            hearts,
            vm.uiState.value.game!!
                .hearts,
        )
    }

    @Test
    fun winningDailyRecordsDailyWin() {
        val vm = loadedVm()
        vm.setGameMode(GameMode.DAILY)
        awaitState("daily ready", vm) { it.mode == GameMode.DAILY && it.game != null && !it.generating }
        val before = blocking { vm.dataStore.puzzlesCompleted.first() }
        val g = vm.uiState.value.game!!
        for (i in g.puzzle.solution.indices
            .filter { g.puzzle.solution[it] }) {
            vm.tapCell(i)
        }
        awaitState("daily won", vm) { it.game?.isWon == true }
        awaitStore("daily completion recorded") { vm.dataStore.puzzlesCompleted.first { it > before } }
        awaitState("daily streak recorded", vm) {
            it.dailyDone && it.dailyStreak >= 1 && !it.generating
        }
    }

    @Test
    fun completingALineAutoCrossesAndPersistsThenUndoRemoves() {
        val vm = loadedVm()
        val g = vm.uiState.value.game!!
        val n = g.size
        val rowCells = (0 until n).map { it }
        val pictureInRow = rowCells.filter { g.puzzle.solution[it] }
        assertTrue(pictureInRow.isNotEmpty())
        for (i in pictureInRow) vm.tapCell(i)
        val after = vm.uiState.value.game!!
        val rowBlanks = rowCells.filterNot { g.puzzle.solution[it] }
        assertTrue(
            rowBlanks.all { it in after.autoCrossed },
            "blank cells of a completed row are auto-crossed: blanks=$rowBlanks auto=${after.autoCrossed}",
        )
        assertTrue(rowBlanks.none { it in after.crossed }, "auto crosses are not manual crosses")
        awaitStore("auto crosses persisted") {
            vm.dataStore.autoCrossedCells.first { it == after.autoCrossed }
        }
        val reloaded = track(NonogramViewModel(app))
        awaitState("reload shows auto crosses", reloaded) {
            it.game?.autoCrossed == after.autoCrossed && it.game?.filled == after.filled
        }
        vm.undo()
        val undone = vm.uiState.value.game!!
        assertTrue(pictureInRow.last() !in undone.filled)
        assertEquals(
            NonogramClues.autoCrossedCells(undone),
            undone.autoCrossed,
            "auto crosses left are exactly the ones the remaining fills justify",
        )
    }

    @Test
    fun retryGenerationReloadsBoard() {
        val vm = loadedVm()
        val before = vm.uiState.value.game!!
        vm.retryGeneration()
        awaitState("reload after retry", vm) { !it.generating && it.game != null }
        assertFalse(vm.uiState.value.generationFailed)
        assertEquals(
            before.puzzle,
            vm.uiState.value.game!!
                .puzzle,
        )
    }

    @Test
    fun reminderActionsUpdateState() {
        val vm = loadedVm()
        vm.setReminderEnabled(true)
        awaitFlow("reminder enabled", vm.reminderEnabled) { it }
        vm.setReminderTime(7, 30)
        awaitFlow("reminder time", vm.reminderMinutesOfDay) { it == 450L }
        vm.setReminderEnabled(false)
        awaitFlow("reminder disabled", vm.reminderEnabled) { !it }
    }

    @Test
    fun contractDefaultsAndNoop() {
        val s = NonogramUiState()
        assertEquals(null, s.game)
        assertEquals(GameMode.CASUAL, s.mode)
        assertEquals(1, s.level)
        assertFalse(s.generating)
        val ss = SettingsUiState()
        assertFalse(ss.reminderEnabled)
        assertEquals(20, ss.reminderHour)
        NonogramGameActions.Noop.tapCell(0)
        NonogramGameActions.Noop.crossCell(0)
        NonogramGameActions.Noop.setMarkMode(MarkMode.CROSS)
        NonogramGameActions.Noop.nextLevel()
        NonogramGameActions.Noop.restartLevel()
        NonogramGameActions.Noop.setGameMode(GameMode.DAILY)
        NonogramGameActions.Noop.retryGeneration()
        SettingsActions.Noop.setReminderEnabled(true)
        SettingsActions.Noop.setReminderTime(1, 2)
        assertEquals(listOf("settings", "datastore_default"), AppBackupAgent().datastoreNames)
    }

    @Test
    fun achievementsManagerBackfillDoesNotCrash() {
        val vm = loadedVm()
        blocking { vm.dataStore.recordCompletedOnce(-999_999L) }
        awaitFlow("achievements manager loads", vm.achievementsManager) { it != null }
        val manager = assertNotNull(vm.achievementsManager.value)
        manager.checkExistingAchievements()
        awaitStore("backfill unlocks land") {
            manager.getAchievementStatuses().first { statuses ->
                statuses.any { it.achievement.id == "first_puzzle" && it.isUnlocked }
            }
        }
        assertTrue(manager.achievements.any { it.id == "first_puzzle" })
        assertTrue(manager.achievements.any { it.id == "daily_streak_30" })
    }
}
