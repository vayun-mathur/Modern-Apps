package com.vayunmathur.games.sudoku.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class SudokuProgressCodecTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val config = GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = false)

    private fun midGame(): SavedSudokuGame {
        val size = BoardSize.SIX
        val givens = List(size.cellCount) { if (it % 3 == 0) (it % size.side) + 1 else 0 }
        val solution = List(size.cellCount) { (it % size.side) + 1 }
        val game = SudokuGameState(
            size = size,
            difficulty = Difficulty.EASY,
            givens = givens,
            solution = solution,
            entries = List(size.cellCount) { if (it == 1) 4 else 0 },
            notes = List(size.cellCount) { if (it == 2) 0b101 else 0 },
            selected = 1,
            notesMode = true,
            moveCount = 3,
            hintsUsed = 1,
            usedUndo = true,
            answerMode = false,
            livesRemaining = 2,
        )
        val history = listOf(
            SudokuSnapshot(List(size.cellCount) { 0 }, List(size.cellCount) { 0 }),
        )
        return SavedSudokuGame(game, history, elapsedSeconds = 87, madeMistake = true)
    }

    @Test
    fun midGameRoundTripsThroughCodec() {
        val saved = midGame()
        assertEquals(saved, SudokuProgressCodec.decode(SudokuProgressCodec.encode(saved), config))
    }

    @Test
    fun madeMistakeRoundTripsEvenWhenNoWrongEntryRemains() {
        // The wrong digit was erased before the save: the board is clean, so only
        // the persisted flag can still say a mistake happened in this game.
        val saved = midGame().let {
            it.copy(game = it.game.copy(entries = List(it.game.size.cellCount) { 0 }))
        }
        val decoded = SudokuProgressCodec.decode(SudokuProgressCodec.encode(saved), config)
        assertEquals(saved, decoded)
        assertTrue(decoded!!.madeMistake)
    }

    @Test
    fun legacySaveWithoutMadeMistakeFallsBackToWrongEntriesOnBoard() {
        // Saves written before the flag existed: a wrong entry still showing is
        // the only mistake evidence they carry, and it must still be honoured.
        val encoded = SudokuProgressCodec.encode(midGame())
        val legacy = encoded.replace("\"madeMistake\":true,", "")
        assertTrue(legacy != encoded, "the field must really be stripped: $encoded")
        assertTrue(SudokuProgressCodec.decode(legacy, config)!!.madeMistake)
    }

    @Test
    fun mismatchedConfigAndCorruptJsonAreDropped() {
        val encoded = SudokuProgressCodec.encode(midGame())
        assertNull(SudokuProgressCodec.decode(encoded, GameConfig(BoardSize.NINE, Difficulty.EASY)))
        assertNull(SudokuProgressCodec.decode(encoded, GameConfig(BoardSize.SIX, Difficulty.HARD)))
        assertNull(
            SudokuProgressCodec.decode(
                encoded,
                GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true),
            ),
        )
        assertNull(SudokuProgressCodec.decode("not json", config))
        assertNull(SudokuProgressCodec.decode("""{"v":2}""", config))
    }

    @Test
    fun aGivenThatContradictsTheSolutionIsDropped() {
        // A given that disagrees with the solution can never be fixed in play:
        // givens cannot be edited, valueAt prefers the given, so isComplete is
        // unreachable, and wrongIndices keeps sending every hint at that cell
        // even though writing its entry changes nothing the board shows.
        val saved = midGame()
        val givenIndex = saved.game.givens.indices.first { saved.game.givens[it] != 0 }
        val wrongGiven = (1..saved.game.size.side).first { it != saved.game.solution[givenIndex] }
        val corrupted = saved.copy(
            game = saved.game.copy(
                givens = saved.game.givens.toMutableList().also { it[givenIndex] = wrongGiven },
                entries = List(saved.game.size.cellCount) {
                    if (saved.game.givens[it] != 0) 0 else saved.game.solution[it]
                },
            ),
        )
        assertTrue(corrupted.game.isWrong(givenIndex), "the trapped cell reads as a mistake")
        assertFalse(
            corrupted.game.isComplete,
            "even with every playable cell solved, the board can never complete",
        )
        assertNull(
            SudokuProgressCodec.decode(SudokuProgressCodec.encode(corrupted), config),
            "a save whose givens contradict its solution must start fresh, not restore a dead board",
        )
    }

    @Test
    fun aCompletedBoardIsDropped() {
        // A legal 6x6 solution (2x3 boxes); givens on the diagonal, every other
        // cell entered correctly, so the board is already solved.
        val solution = listOf(
            1, 2, 3, 4, 5, 6,
            4, 5, 6, 1, 2, 3,
            2, 3, 1, 5, 6, 4,
            5, 6, 4, 2, 3, 1,
            3, 1, 2, 6, 4, 5,
            6, 4, 5, 3, 1, 2,
        )
        val givens = List(solution.size) { if (it % 7 == 0) solution[it] else 0 }
        val completed = SavedSudokuGame(
            game = SudokuGameState(
                size = BoardSize.SIX,
                difficulty = Difficulty.EASY,
                givens = givens,
                solution = solution,
                entries = List(solution.size) { if (givens[it] == 0) solution[it] else 0 },
                notes = List(solution.size) { 0 },
            ),
            history = emptyList(),
            elapsedSeconds = 42,
        )
        assertTrue(completed.game.isComplete, "the fixture board really is solved")
        assertFalse(completed.game.isWon, "and the codec stores no won flag to restore")
        assertNull(
            SudokuProgressCodec.decode(SudokuProgressCodec.encode(completed), config),
            "a completed board is a finished game, not an in-progress save: restoring " +
                "it shows a solved grid the win check never sees",
        )
    }

    @Test
    fun aCompletedAnswerModeBoardIsDropped() {
        val solved = listOf(
            1, 2, 3, 4, 5, 6,
            4, 5, 6, 1, 2, 3,
            2, 3, 1, 5, 6, 4,
            5, 6, 4, 2, 3, 1,
            3, 1, 2, 6, 4, 5,
            6, 4, 5, 3, 1, 2,
        )
        val givens = List(solved.size) { if (it % 7 == 0) solved[it] else 0 }
        val completed = SavedSudokuGame(
            game = SudokuGameState(
                size = BoardSize.SIX,
                difficulty = Difficulty.EASY,
                givens = givens,
                solution = solved,
                entries = List(solved.size) { if (givens[it] == 0) solved[it] else 0 },
                notes = List(solved.size) { 0 },
                answerMode = true,
            ),
            history = emptyList(),
            elapsedSeconds = 9,
        )
        assertTrue(completed.game.isComplete)
        assertFalse(completed.game.isGameOver, "a solved board is never out-of-lives")
        assertNull(
            SudokuProgressCodec.decode(
                SudokuProgressCodec.encode(completed),
                GameConfig(BoardSize.SIX, Difficulty.EASY, answerMode = true),
            ),
        )
    }

    @Test
    fun midGameRoundTripsThroughDataStore() = runBlocking {
        val store = SudokuDataStore(context)
        store.clearInProgress(config.variant)
        val saved = midGame()
        store.saveInProgress(saved)
        assertEquals(saved, assertNotNull(SudokuDataStore(context).loadInProgress(config)))
        // A different variant has no saved game.
        assertNull(store.loadInProgress(GameConfig(BoardSize.SIX, Difficulty.HARD)))
        store.clearInProgress(config.variant)
        assertNull(store.loadInProgress(config))
    }
}
