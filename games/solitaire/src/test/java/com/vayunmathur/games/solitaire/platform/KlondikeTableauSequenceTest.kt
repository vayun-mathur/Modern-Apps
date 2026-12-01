package com.vayunmathur.games.solitaire.platform

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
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
 * Klondike tableau-to-tableau may only carry a descending alternating-colour
 * sequence (the same rule FreeCell and Spider enforce on their moving runs).
 * A run that is not such a sequence must be rejected on every entry path:
 * the direct move, a drag, and tap-to-move.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KlondikeTableauSequenceTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private fun vm() = SolitaireViewModel(app)
    private fun c(suit: Suit, rank: Rank) = Card(suit, rank)

    /** Col 0 holds [run] face-up; col 1 holds the red Ten it would land on. */
    private fun stateWith(run: List<Card>) = KlondikeState(
        tableauPiles = listOf(
            TableauPile(faceUp = run),
            TableauPile(faceUp = listOf(c(Suit.HEARTS, Rank.TEN))),
        ) + List(5) { TableauPile() },
    )

    private fun setK(vm: SolitaireViewModel, state: KlondikeState) {
        vm.uiStateInternal.value = SolitaireUiState(gameMode = GameMode.KLONDIKE, klondike = state)
    }

    @Test fun nonSequenceRunsAreRejectedByTheDirectMove() {
        // Same-colour descent (9S on 8S) is not a movable Klondike sequence,
        // even though its first card fits the red Ten.
        val vm = vm()
        val state = stateWith(listOf(c(Suit.SPADES, Rank.NINE), c(Suit.SPADES, Rank.EIGHT)))
        setK(vm, state)
        vm.klondikeMoveTableauToTableau(0, 0, 1)
        assertEquals(state, vm.uiState.value.klondike)
        assertTrue(vm.uiState.value.history.isEmpty())

        // Non-descending run (8S under 9H, grabbed at the Eight) also rejected.
        val vm2 = vm()
        val state2 = stateWith(listOf(c(Suit.SPADES, Rank.EIGHT), c(Suit.HEARTS, Rank.NINE)))
        setK(vm2, state2)
        vm2.klondikeMoveTableauToTableau(0, 0, 1)
        assertEquals(state2, vm2.uiState.value.klondike)

        // Same-colour pair through the other black suit.
        val vm3 = vm()
        val state3 = stateWith(listOf(c(Suit.SPADES, Rank.NINE), c(Suit.CLUBS, Rank.EIGHT)))
        setK(vm3, state3)
        vm3.klondikeMoveTableauToTableau(0, 0, 1)
        assertEquals(state3, vm3.uiState.value.klondike)
    }

    @Test fun nonSequenceRunIsRejectedByDragAndTapToMove() {
        val run = listOf(c(Suit.SPADES, Rank.NINE), c(Suit.SPADES, Rank.EIGHT))
        val state = stateWith(run)

        val dragVm = vm()
        setK(dragVm, state)
        dragVm.dropTargets["tableau_1"] = Rect(0f, 0f, 100f, 100f)
        dragVm.tryMoveByDrag("tableau_0_0", Offset(50f, 50f), IntSize(50, 50))
        assertEquals(state, dragVm.uiState.value.klondike)

        // Tap-to-move must not name the tableau target either.
        val tapVm = vm()
        setK(tapVm, state)
        tapVm.autoMove("tableau_0_0")
        assertEquals(state, tapVm.uiState.value.klondike)
    }

    @Test fun legalAlternatingSequenceStillMoves() {
        val vm = vm()
        val down = c(Suit.CLUBS, Rank.THREE)
        val state = KlondikeState(
            tableauPiles = listOf(
                TableauPile(
                    faceDown = listOf(down),
                    faceUp = listOf(c(Suit.SPADES, Rank.NINE), c(Suit.HEARTS, Rank.EIGHT)),
                ),
                TableauPile(faceUp = listOf(c(Suit.HEARTS, Rank.TEN))),
            ) + List(5) { TableauPile() },
        )
        setK(vm, state)
        vm.klondikeMoveTableauToTableau(0, 0, 1)
        val k = vm.uiState.value.klondike!!
        assertEquals(1, k.moveCount)
        assertEquals(
            listOf(c(Suit.HEARTS, Rank.TEN), c(Suit.SPADES, Rank.NINE), c(Suit.HEARTS, Rank.EIGHT)),
            k.tableauPiles[1].faceUp,
        )
        // Source auto-flips as before.
        assertEquals(listOf(down), k.tableauPiles[0].faceUp)
        assertTrue(k.tableauPiles[0].faceDown.isEmpty())

        // A single top card is a one-card sequence and still moves.
        val vm2 = vm()
        setK(vm2, stateWith(listOf(c(Suit.SPADES, Rank.NINE))))
        vm2.klondikeMoveTableauToTableau(0, 0, 1)
        assertEquals(1, vm2.uiState.value.klondike!!.moveCount)
    }
}
