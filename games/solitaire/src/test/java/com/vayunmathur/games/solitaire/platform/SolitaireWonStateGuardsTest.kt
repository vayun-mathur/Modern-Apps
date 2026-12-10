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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class SolitaireWonStateGuardsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun undoAndGiveUpOnWonGameDoNotReopenBoardOrResetWinStreak() {
        val vm = SolitaireViewModel(app)
        val fullSuits = Suit.entries.map { suit -> Rank.entries.map { rank -> Card(suit, rank) } }
        val almostWonFoundations = fullSuits.mapIndexed { idx, pile ->
            if (idx == 0) pile.dropLast(1) else pile
        }
        val finalKing = fullSuits[0].last()
        val preWin = KlondikeState(
            waste = listOf(finalKing),
            foundations = almostWonFoundations,
            tableauPiles = List(7) { TableauPile() },
            variant = "KLONDIKE_TEST_GUARD",
        )
        vm.uiStateInternal.value = SolitaireUiState(gameMode = GameMode.KLONDIKE, klondike = preWin)

        vm.klondikeMoveWasteToFoundation(0)
        assertTrue(vm.uiState.value.klondike!!.isWon)
        val winsAfterFirstWin = vm.statsRepository.getStats(GameMode.KLONDIKE, "KLONDIKE_TEST_GUARD").gamesWon
        val streakAfterWin = vm.statsRepository.getStats(GameMode.KLONDIKE, "KLONDIKE_TEST_GUARD").currentWinStreak
        assertTrue(streakAfterWin >= 1)

        // Undoing a won deal and re-winning it must not double-count stats or streak.
        vm.undo()
        vm.klondikeMoveWasteToFoundation(0)
        assertTrue(vm.uiState.value.klondike!!.isWon)
        assertEquals(
            winsAfterFirstWin,
            vm.statsRepository.getStats(GameMode.KLONDIKE, "KLONDIKE_TEST_GUARD").gamesWon,
            "re-winning the same deal after undo must not double-count wins",
        )

        // GiveUp on a won game (as GameBoardScreen calls on exit) must NOT record a loss / reset streak.
        vm.giveUp()
        assertEquals(
            streakAfterWin,
            vm.statsRepository.getStats(GameMode.KLONDIKE, "KLONDIKE_TEST_GUARD").currentWinStreak,
            "giveUp on a won game must preserve the win streak",
        )
    }

    @Test
    fun sameColumnTableauMovesAreNoOps() {
        val vm = SolitaireViewModel(app)
        vm.selectMode(GameMode.KLONDIKE)
        val kBefore = vm.uiState.value.klondike!!
        vm.klondikeMoveTableauToTableau(0, 0, 0)
        assertEquals(kBefore, vm.uiState.value.klondike)

        vm.selectMode(GameMode.FREECELL)
        val fBefore = vm.uiState.value.freeCell!!
        vm.freeCellMoveTableauToTableau(0, fBefore.tableauPiles[0].lastIndex, 0)
        assertEquals(fBefore, vm.uiState.value.freeCell)

        vm.selectMode(GameMode.SPIDER)
        val sBefore = vm.uiState.value.spider!!
        vm.spiderMoveCards(0, 0, 0)
        assertEquals(sBefore, vm.uiState.value.spider)
    }
}
