package com.vayunmathur.games.solitaire.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.DrawMode
import com.vayunmathur.games.solitaire.data.KlondikeDifficulty
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.Suit
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.AUTO_COMPLETE_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.BACK_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONGRATULATIONS_TITLE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONTINUE_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.EMPTY_STOCK_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.EMPTY_WASTE_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.KLONDIKE_MODE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.NEW_GAME_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.PASSES_UNLIMITED_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.SKIP_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.UNDO_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.assertModeCardShowsRatio
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.launchSeededGame
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.pollUntil
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.waitFind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive Klondike E2E tests using deterministic deck-valid fixtures: stock draw/redeal
 * across limited/unlimited/single-pass rules, tap-to-foundation + face-down flip, waste-to-tableau,
 * Undo reversals, Auto Complete, Skip, and Win Overlay actions.
 */
@RunWith(AndroidJUnit4::class)
class KlondikeComprehensiveE2eTest {
    @Test
    fun klondike_drawOneTwoPasses_redealExhaustsPasses_andUndoRestores() {
        val stockCards = listOf(Card(Suit.SPADES, Rank.TWO), Card(Suit.SPADES, Rank.ACE))
        val fixture =
            SolitaireE2eFixtures.klondikeStockFixture(
                stockCards = stockCards,
                drawMode = DrawMode.DRAW_ONE,
                difficulty = KlondikeDifficulty.TWO_PASSES,
            )
        val (device, _, packageName) = launchSeededGame(fixture)

        // Draw both stock cards.
        waitFind(device, By.desc("Stock, 2 cards left"), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Stock did not drop to 1 card",
            waitFind(device, By.desc("Stock, 1 card left"), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Ace of Spades not on waste",
            waitFind(device, By.desc("Ace of Spades, face up"), CONTENT_TIMEOUT_MS),
        )
        waitFind(device, By.desc("Stock, 1 card left"), CONTENT_TIMEOUT_MS)!!.click()

        // Empty stock shows 1 pass left; tapping recycles waste back to stock.
        val redealSlot = waitFind(device, By.desc("Redeal stock, 1 pass left"), CONTENT_TIMEOUT_MS)
        assertNotNull("Empty stock did not advertise 1 pass left", redealSlot)
        redealSlot!!.click()
        assertTrue(
            "Redeal did not restore 2-card stock and empty waste",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 2 cards left")) != null &&
                    device.findObject(By.desc(EMPTY_WASTE_DESC)) != null &&
                    device.findObject(By.text("Moves: 3")) != null
            },
        )

        // Exhaust stock a second time: no passes remain, so stock becomes Empty stock.
        waitFind(device, By.desc("Stock, 2 cards left"), CONTENT_TIMEOUT_MS)!!.click()
        waitFind(device, By.desc("Stock, 1 card left"), CONTENT_TIMEOUT_MS)!!.click()
        val exhausted = waitFind(device, By.desc(EMPTY_STOCK_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("Exhausted stock did not show Empty stock", exhausted)
        exhausted!!.click()
        assertNotNull(
            "Tapping exhausted stock should remain Empty stock",
            waitFind(device, By.desc(EMPTY_STOCK_DESC), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Tapping exhausted stock must not increment moves",
            waitFind(device, By.text("Moves: 5"), SHORT_TIMEOUT_MS),
        )

        // Undo returns the second card to stock.
        waitFind(device, By.text(UNDO_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Undo did not restore stock from exhausted state",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 1 card left")) != null &&
                    device.findObject(By.text("Moves: 4")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun klondike_drawThreeRelaxed_drawsThreeAndRecyclesUnlimited() {
        val stockCards =
            listOf(
                Card(Suit.SPADES, Rank.ACE),
                Card(Suit.SPADES, Rank.TWO),
                Card(Suit.SPADES, Rank.THREE),
                Card(Suit.SPADES, Rank.FOUR),
            )
        val fixture =
            SolitaireE2eFixtures.klondikeStockFixture(
                stockCards = stockCards,
                drawMode = DrawMode.DRAW_THREE,
                difficulty = KlondikeDifficulty.RELAXED,
            )
        val (device, _, packageName) = launchSeededGame(fixture)

        // First tap draws 3 cards (4 -> 1); top of waste becomes Two of Spades.
        waitFind(device, By.desc("Stock, 4 cards left"), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Draw 3 did not leave 1 stock card with Two of Spades on waste",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 1 card left")) != null &&
                    device.findObject(By.desc("Two of Spades, face up")) != null
            },
        )

        // Second tap draws the remaining card -> Unlimited passes recycle slot.
        waitFind(device, By.desc("Stock, 1 card left"), CONTENT_TIMEOUT_MS)!!.click()
        val unlimitedSlot = waitFind(device, By.desc(PASSES_UNLIMITED_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("Relaxed empty stock did not show Unlimited passes", unlimitedSlot)
        unlimitedSlot!!.click()
        assertTrue(
            "Unlimited recycle did not restore 4-card stock and empty waste",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 4 cards left")) != null &&
                    device.findObject(By.desc(EMPTY_WASTE_DESC)) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun klondike_hardSinglePass_cannotRecycleAfterExhaustingStock() {
        val fixture =
            SolitaireE2eFixtures.klondikeStockFixture(
                stockCards = listOf(Card(Suit.SPADES, Rank.ACE)),
                drawMode = DrawMode.DRAW_ONE,
                difficulty = KlondikeDifficulty.HARD,
            )
        val (device, _, packageName) = launchSeededGame(fixture)

        waitFind(device, By.desc("Stock, 1 card left"), CONTENT_TIMEOUT_MS)!!.click()
        val emptyStock = waitFind(device, By.desc(EMPTY_STOCK_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("Hard single-pass empty stock did not show Empty stock", emptyStock)
        emptyStock!!.click()
        assertNotNull(
            "Single-pass stock must not recycle",
            waitFind(device, By.desc(EMPTY_STOCK_DESC), SHORT_TIMEOUT_MS),
        )
        assertNotNull("Blocked recycle must not add a move", waitFind(device, By.text("Moves: 1"), SHORT_TIMEOUT_MS))

        waitFind(device, By.text(UNDO_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Undo did not restore single-pass stock",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 1 card left")) != null &&
                    device.findObject(By.desc(EMPTY_WASTE_DESC)) != null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun klondike_tapTableauAceToFoundationFlipsFaceDown_andTapWasteToTableau_undoReversesBoth() {
        val fixture = SolitaireE2eFixtures.klondikeTapAndFlipFixture()
        val (device, _, packageName) = launchSeededGame(fixture)

        assertNotNull("Hearts foundation should start empty", device.findObject(By.desc("Empty Hearts foundation")))
        assertTrue(
            "Face-down Five of Diamonds should not be visible yet",
            device.findObject(By.desc("Five of Diamonds, face up")) == null,
        )

        // Tap Ace of Hearts on tableau col 0 -> moves to Hearts foundation and flips Five of Diamonds face up.
        val aceHearts = waitFind(device, By.desc("Ace of Hearts, face up"), CONTENT_TIMEOUT_MS)
        assertNotNull("Ace of Hearts missing from tableau", aceHearts)
        aceHearts!!.click()
        assertTrue(
            "Tapping Ace of Hearts did not move to foundation and flip Five of Diamonds",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Empty Hearts foundation")) == null &&
                    device.findObject(By.desc("Five of Diamonds, face up")) != null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )

        // Tap Six of Clubs on waste -> moves onto Seven of Hearts on tableau col 1, emptying waste.
        val sixClubs = waitFind(device, By.desc("Six of Clubs, face up"), CONTENT_TIMEOUT_MS)
        assertNotNull("Six of Clubs missing from waste", sixClubs)
        sixClubs!!.click()
        assertTrue(
            "Tapping waste Six of Clubs did not move it onto Seven of Hearts",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(EMPTY_WASTE_DESC)) != null &&
                    device.findObject(By.text("Moves: 2")) != null
            },
        )

        // Undo #1 returns Six of Clubs to waste.
        waitFind(device, By.text(UNDO_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "First Undo did not return Six of Clubs to waste",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc(EMPTY_WASTE_DESC)) == null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )

        // Undo #2 returns Ace of Hearts from foundation and flips Five of Diamonds back face down.
        waitFind(device, By.text(UNDO_BUTTON), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Second Undo did not restore empty foundation and face-down card",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Empty Hearts foundation")) != null &&
                    device.findObject(By.desc("Five of Diamonds, face up")) == null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun klondike_autoComplete_winsAndNewGameDealsFreshBoard() {
        // 4 Kings left off foundations: fast animated completion.
        val fixture = SolitaireE2eFixtures.klondikeAutoCompleteFixture(foundationMaxRank = Rank.QUEEN)
        val (device, _, packageName) = launchSeededGame(fixture)

        val autoComplete = waitFind(device, By.text(AUTO_COMPLETE_BUTTON), CONTENT_TIMEOUT_MS)
        assertNotNull("Auto Complete button did not appear on all-face-up board", autoComplete)
        autoComplete!!.click()

        assertNotNull(
            "Win overlay did not appear after Auto Complete",
            waitFind(device, By.text(CONGRATULATIONS_TITLE), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Win overlay missing Time row", waitFind(device, By.text("Time"), SHORT_TIMEOUT_MS))
        assertNotNull("Win overlay missing Moves row", waitFind(device, By.text("Moves"), SHORT_TIMEOUT_MS))

        // Tap New Game on WinOverlay -> deals a fresh Klondike board.
        val newGame = waitFind(device, By.text(NEW_GAME_BUTTON), CONTENT_TIMEOUT_MS)
        assertNotNull("New Game button missing on Win overlay", newGame)
        newGame!!.click()
        assertTrue(
            "New Game from Win overlay did not deal a fresh Klondike board",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(CONGRATULATIONS_TITLE)) == null &&
                    device.findObject(By.desc("Stock, 24 cards left")) != null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun klondike_autoCompleteSkip_finishesImmediatelyAndBackUpdatesStats() {
        // 28 cards left off foundations (7..K per suit): long enough to observe and tap Skip.
        val fixture = SolitaireE2eFixtures.klondikeAutoCompleteFixture(foundationMaxRank = Rank.SIX)
        val (device, _, packageName) = launchSeededGame(fixture)

        val autoComplete = waitFind(device, By.text(AUTO_COMPLETE_BUTTON), CONTENT_TIMEOUT_MS)
        assertNotNull("Auto Complete button did not appear", autoComplete)
        autoComplete!!.click()

        // Tap Skip if still animating; either way it must finish to the win overlay.
        try {
            waitFind(device, By.text(SKIP_BUTTON), SHORT_TIMEOUT_MS)?.click()
        } catch (_: StaleObjectException) {
            // Auto Complete finished right before Skip could be tapped.
        }
        assertNotNull(
            "Win overlay did not appear after Auto Complete / Skip",
            waitFind(device, By.text(CONGRATULATIONS_TITLE), CONTENT_TIMEOUT_MS),
        )

        // Tap Back on WinOverlay -> returns Home, Continue cleared, Klondike stats updated to 1/1.
        val back = waitFind(device, By.text(BACK_BUTTON), CONTENT_TIMEOUT_MS)
        assertNotNull("Back button missing on Win overlay", back)
        back!!.click()
        assertNotNull(
            "Home screen did not appear after Win overlay Back",
            waitFind(device, By.text(NEW_GAME_BUTTON), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Continue button should be cleared after winning",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(CONTINUE_BUTTON)) == null },
        )
        assertModeCardShowsRatio(device, KLONDIKE_MODE, "1/1")
        assertEquals(packageName, device.currentPackageName)
    }
}
