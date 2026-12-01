package com.vayunmathur.games.minesweeper.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MinesweeperProgressCodecTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val config = GameConfig(BoardSize.SMALL, Difficulty.EASY)

    private fun midGame(): SavedMinesweeperGame {
        val base = MinesweeperGameState.empty(config)
        val cells = base.cellCount
        // Ten mines placed clear of the revealed corner, matching EASY on SMALL (8 mines -> use count below).
        val mines = List(cells) { it in setOf(20, 21, 30, 40, 50, 60, 70, 79) }
        val counts = List(cells) { index ->
            if (mines[index]) 0 else neighbourIndices(base.cols, base.rows, index).count { mines[it] }
        }
        val game = base.copy(
            mines = mines,
            neighbourCounts = counts,
            revealed = List(cells) { it == 0 || it == 1 },
            flagged = List(cells) { it == 20 },
            started = true,
        )
        return SavedMinesweeperGame(game, elapsedSeconds = 42, tapMode = TapMode.FLAG, placedAnyFlag = true)
    }

    @Test
    fun midGameRoundTripsThroughCodec() {
        val saved = midGame()
        assertEquals(saved, MinesweeperProgressCodec.decode(MinesweeperProgressCodec.encode(saved), config))
    }

    @Test
    fun mismatchedConfigAndCorruptJsonAreDropped() {
        val encoded = MinesweeperProgressCodec.encode(midGame())
        assertNull(MinesweeperProgressCodec.decode(encoded, GameConfig(BoardSize.MEDIUM, Difficulty.EASY)))
        assertNull(MinesweeperProgressCodec.decode(encoded, GameConfig(BoardSize.SMALL, Difficulty.HARD)))
        assertNull(MinesweeperProgressCodec.decode("not json", config))
        assertNull(MinesweeperProgressCodec.decode("""{"v":2}""", config))
    }

    @Test
    fun saveWithARevealedMineIsDropped() {
        // Index 20 is a mine in the fixture. A revealed mine means the field was
        // lost, so it cannot restore as a PLAYING game with that mine open.
        val saved = midGame()
        val tampered = saved.copy(
            game = saved.game.copy(
                revealed = saved.game.revealed.mapIndexed { i, v -> v || i == 20 },
                flagged = saved.game.flagged.mapIndexed { i, v -> if (i == 20) false else v },
            ),
        )
        assertNull(MinesweeperProgressCodec.decode(MinesweeperProgressCodec.encode(tampered), config))
    }

    @Test
    fun saveWithEverySafeCellRevealedIsDropped() {
        // Every non-mine cell open is a won field; restoring it as PLAYING would
        // let the next dig on a mine turn a finished win into a loss.
        val saved = midGame()
        val tampered = saved.copy(
            game = saved.game.copy(
                revealed = saved.game.mines.map { !it },
                flagged = List(saved.game.cellCount) { false },
            ),
        )
        assertNull(MinesweeperProgressCodec.decode(MinesweeperProgressCodec.encode(tampered), config))
    }

    @Test
    fun saveWithStartedFieldButNothingRevealedIsDropped() {
        // Mines are laid and the tapped cell opened in the same step (dig lays,
        // then reveals, and only the revealed result is ever saved), so a started
        // field always has at least the opening cell open. A save claiming
        // started with nothing revealed restores as a field the ViewModel will
        // not re-lay (it trusts started), so the first tap could hit a laid
        // mine and lose on the opening move; it must be dropped, not restored.
        val saved = midGame()
        val tampered = saved.copy(
            game = saved.game.copy(
                revealed = List(saved.game.cellCount) { false },
                flagged = List(saved.game.cellCount) { false },
            ),
        )
        assertNull(MinesweeperProgressCodec.decode(MinesweeperProgressCodec.encode(tampered), config))
    }

    @Test
    fun saveWithAFlagButNoPlacedFlagIsDropped() {
        // The fixture has a flag on the mine at index 20. The only way a flag
        // appears during play is ViewModel.toggleFlag, which records that a
        // flag was placed before the field is ever saved, so a save carrying a
        // flag while claiming none was placed cannot come from play. Restoring
        // it would clear the field with that flag on the board yet still earn
        // "clear a field without placing a single flag".
        val saved = midGame()
        assertTrue(saved.game.flagged[20])
        assertTrue(saved.placedAnyFlag)
        val tampered = saved.copy(placedAnyFlag = false)
        assertNull(MinesweeperProgressCodec.decode(MinesweeperProgressCodec.encode(tampered), config))
    }

    @Test
    fun midGameRoundTripsThroughStore() {
        val store = InProgressField(app)
        store.clear(config.variant)
        val saved = midGame()
        store.save(config, saved)
        assertEquals(saved, assertNotNull(InProgressField(app).load(config)))
        assertNull(store.load(GameConfig(BoardSize.SMALL, Difficulty.HARD)))
        store.clear(config.variant)
        assertNull(store.load(config))
    }
}
