package com.vayunmathur.games.solitaire.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.KlondikeState
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.SolitaireUiState
import com.vayunmathur.games.solitaire.data.Suit
import com.vayunmathur.games.solitaire.data.TableauPile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Undo restores the board position from before the move, but the game clock
 * is session time, not board position: the seconds spent thinking after a
 * move must not be refunded by undoing it (best times are recorded from
 * elapsedSeconds). The move count still rewinds with the move itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UndoTimerTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun klondikeUndoKeepsElapsedSeconds() {
        val vm = SolitaireViewModel(app)
        val ace = Card(Suit.HEARTS, Rank.ACE)
        vm.uiStateInternal.value = SolitaireUiState(
            gameMode = GameMode.KLONDIKE,
            klondike = KlondikeState(
                stock = listOf(ace),
                tableauPiles = List(7) { TableauPile() },
                elapsedSeconds = 10,
            ),
        )
        vm.drawFromStock()
        repeat(3) { vm.incrementTimer() }
        assertEquals(13, vm.uiState.value.klondike!!.elapsedSeconds)
        vm.undo()
        val k = vm.uiState.value.klondike!!
        // Board is restored exactly as before the draw...
        assertEquals(listOf(ace), k.stock)
        assertTrue(k.waste.isEmpty())
        assertEquals(0, k.moveCount)
        assertTrue(k.usedUndo)
        // ...but the clock is not turned back.
        assertEquals(13, k.elapsedSeconds)
        // And it keeps ticking from the live time, not the snapshot's.
        vm.incrementTimer()
        assertEquals(14, vm.uiState.value.klondike!!.elapsedSeconds)
    }

    @Test
    fun spiderUndoKeepsElapsedSeconds() {
        val vm = SolitaireViewModel(app)
        vm.selectMode(GameMode.SPIDER)
        repeat(5) { vm.incrementTimer() }
        vm.dealSpiderStock()
        repeat(2) { vm.incrementTimer() }
        assertEquals(7, vm.uiState.value.spider!!.elapsedSeconds)
        vm.undo()
        val s = vm.uiState.value.spider!!
        assertEquals(0, s.moveCount)
        assertTrue(s.usedUndo)
        assertEquals(7, s.elapsedSeconds)
    }

    @Test
    fun freeCellUndoKeepsElapsedSeconds() {
        val vm = SolitaireViewModel(app)
        vm.selectMode(GameMode.FREECELL)
        val col = vm.uiState.value.freeCell!!.tableauPiles.indexOfFirst { it.isNotEmpty() }
        repeat(4) { vm.incrementTimer() }
        vm.freeCellMoveToFreeCell(col, 0)
        vm.incrementTimer()
        assertEquals(5, vm.uiState.value.freeCell!!.elapsedSeconds)
        vm.undo()
        val f = vm.uiState.value.freeCell!!
        assertEquals(0, f.moveCount)
        assertTrue(f.usedUndo)
        assertEquals(5, f.elapsedSeconds)
    }

    @Test
    fun pyramidUndoKeepsElapsedSeconds() {
        val vm = SolitaireViewModel(app)
        vm.selectMode(GameMode.PYRAMID)
        repeat(6) { vm.incrementTimer() }
        vm.pyramidDealStock()
        repeat(3) { vm.incrementTimer() }
        assertEquals(9, vm.uiState.value.pyramid!!.elapsedSeconds)
        vm.undo()
        val p = vm.uiState.value.pyramid!!
        assertEquals(0, p.moveCount)
        assertTrue(p.usedUndo)
        assertTrue(p.waste.isEmpty())
        assertEquals(9, p.elapsedSeconds)
    }
}
