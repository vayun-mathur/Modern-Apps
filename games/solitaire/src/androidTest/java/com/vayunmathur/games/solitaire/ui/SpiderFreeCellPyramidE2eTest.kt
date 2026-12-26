package com.vayunmathur.games.solitaire.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.Rank
import com.vayunmathur.games.solitaire.data.Suit
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.BACK_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONGRATULATIONS_TITLE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONTINUE_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.DRAG_STEPS
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.EMPTY_STOCK_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.EMPTY_WASTE_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.FREECELL_MODE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.NEW_GAME_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.PASSES_UNLIMITED_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.PYRAMID_MODE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.SHOW_RESULT_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.UNDO_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.VIEW_BOARD_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.assertModeCardShowsRatio
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.isNodeSelected
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.launchSeededGame
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.pollUntil
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.waitFind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for Spider, FreeCell, and Pyramid variants using deterministic
 * deck-valid fixtures: stock deals & empty-column blocks, drag suit completion, tap moves to
 * foundations/free cells, Pyramid King & pair-to-13 removal, selection toggle, Undo, and Win
 * Overlay (including View Board / Show Result / Back).
 */
@RunWith(AndroidJUnit4::class)
class SpiderFreeCellPyramidE2eTest {
    @Test
    fun spider_dealFromStock_dealsTenCards_andUndoRestoresStock() {
        val fixture = SolitaireE2eFixtures.spiderStockDealFixture(leaveEmptyColumn = false)
        val (device, _, packageName) = launchSeededGame(fixture)

        assertNotNull("Completed counter wrong", device.findObject(By.text("Completed: 6/8")))
        val stock = device.wait(Until.findObject(By.desc("Deal from stock, 1 deal left")), CONTENT_TIMEOUT_MS)
        assertNotNull("Spider stock deal button missing", stock)

        stock!!.click()
        assertTrue(
            "Dealing Spider stock did not consume stock group and increment Moves",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Deal from stock, 1 deal left")) == null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )

        device.findObject(By.text(UNDO_BUTTON))!!.click()
        assertTrue(
            "Undo did not restore Spider stock deal",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Deal from stock, 1 deal left")) != null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun spider_dealFromStock_blockedWhenEmptyColumnExists() {
        val fixture = SolitaireE2eFixtures.spiderStockDealFixture(leaveEmptyColumn = true)
        val (device, _, packageName) = launchSeededGame(fixture)

        assertNotNull("Empty column 10 should be visible", device.findObject(By.desc("Empty column 10")))
        val stock = device.wait(Until.findObject(By.desc("Deal from stock, 1 deal left")), CONTENT_TIMEOUT_MS)
        assertNotNull("Spider stock deal button missing", stock)
        stock!!.click()

        // Deal must remain blocked with 0 moves and 1 deal left.
        assertNotNull(
            "Spider stock should stay undealt while a column is empty",
            device.findObject(By.desc("Deal from stock, 1 deal left")),
        )
        assertNotNull("Blocked Spider stock deal must not increment moves", device.findObject(By.text("Moves: 0")))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun spider_dragCompletesSuit_updatesCompletedCounter_andUndoReverses() {
        val fixture = SolitaireE2eFixtures.spiderOneDragToCompleteSuitFixture()
        val (device, _, packageName) = launchSeededGame(fixture)

        assertNotNull("Initial completed counter wrong", device.findObject(By.text("Completed: 6/8")))
        val aceHearts = device.wait(Until.findObject(By.desc("Ace of Hearts, face up")), CONTENT_TIMEOUT_MS)
        val twoHearts = device.wait(Until.findObject(By.desc("Two of Hearts, face up")), CONTENT_TIMEOUT_MS)
        assertNotNull("Ace of Hearts missing", aceHearts)
        assertNotNull("Two of Hearts missing", twoHearts)

        val from = aceHearts!!.visibleBounds
        val to = twoHearts!!.visibleBounds
        device.drag(from.centerX(), from.centerY(), to.centerX(), to.centerY(), DRAG_STEPS)

        assertTrue(
            "Completing Hearts K..A run did not increment Completed: 7/8",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("Completed: 7/8")) != null &&
                    device.findObject(By.desc("Ace of Hearts, face up")) == null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )

        device.findObject(By.text(UNDO_BUTTON))!!.click()
        assertTrue(
            "Undo did not reverse completed Spider suit",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("Completed: 6/8")) != null &&
                    device.findObject(By.desc("Ace of Hearts, face up")) != null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun spider_dragCompletesFinalSuit_showsWinOverlay() {
        val fixture = SolitaireE2eFixtures.spiderOneDragToWinFixture()
        val (device, _, packageName) = launchSeededGame(fixture)

        val aceSpades = device.wait(Until.findObject(By.desc("Ace of Spades, face up")), CONTENT_TIMEOUT_MS)
        val twoSpades = device.wait(Until.findObject(By.desc("Two of Spades, face up")), CONTENT_TIMEOUT_MS)
        assertNotNull("Ace of Spades missing", aceSpades)
        assertNotNull("Two of Spades missing", twoSpades)

        val from = aceSpades!!.visibleBounds
        val to = twoSpades!!.visibleBounds
        device.drag(from.centerX(), from.centerY(), to.centerX(), to.centerY(), DRAG_STEPS)

        assertNotNull(
            "Spider Win overlay did not appear on 8th completed suit",
            device.wait(Until.findObject(By.text(CONGRATULATIONS_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun freeCell_tapToFoundationAndFreeCell_undoReversesBoth() {
        val fixture = SolitaireE2eFixtures.freeCellFoundationAndCellMoveFixture()
        val (device, _, packageName) = launchSeededGame(fixture)

        assertNotNull("Hearts foundation should start empty", device.findObject(By.desc("Empty Hearts foundation")))
        assertNotNull("Free cell 1 should start empty", device.findObject(By.desc("Empty free cell 1")))

        // Tap Ace of Hearts -> auto-moves to Hearts foundation.
        device.wait(Until.findObject(By.desc("Ace of Hearts, face up")), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Ace of Hearts did not move to Hearts foundation",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Empty Hearts foundation")) == null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )

        // Tap King of Spades -> no empty column exists, so auto-moves to Empty free cell 1.
        device.wait(Until.findObject(By.desc("King of Spades, face up")), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "King of Spades did not move to Empty free cell 1",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Empty free cell 1")) == null &&
                    device.findObject(By.text("Moves: 2")) != null
            },
        )

        // Two Undos restore free cell 1, Hearts foundation, and Moves: 0.
        device.findObject(By.text(UNDO_BUTTON))!!.click()
        assertTrue(
            "First Undo did not restore Empty free cell 1",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Empty free cell 1")) != null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )
        device.findObject(By.text(UNDO_BUTTON))!!.click()
        assertTrue(
            "Second Undo did not restore Empty Hearts foundation",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Empty Hearts foundation")) != null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun freeCell_winOverlay_viewBoardShowResultAndBackUpdatesStats() {
        val fixture = SolitaireE2eFixtures.freeCellOneTapToWinFixture()
        val (device, _, packageName) = launchSeededGame(fixture)

        device.wait(Until.findObject(By.desc("King of Clubs, face up")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "FreeCell Win overlay did not appear",
            device.wait(Until.findObject(By.text(CONGRATULATIONS_TITLE)), CONTENT_TIMEOUT_MS),
        )

        // Toggle View Board -> Show Result.
        device.wait(Until.findObject(By.text(VIEW_BOARD_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "View Board did not hide result card and show bottom bar",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(SHOW_RESULT_BUTTON)) != null &&
                    device.findObject(By.text(CONGRATULATIONS_TITLE)) == null
            },
        )
        device.findObject(By.text(SHOW_RESULT_BUTTON))!!.click()
        assertNotNull(
            "Show Result did not bring back Congratulations card",
            device.wait(Until.findObject(By.text(CONGRATULATIONS_TITLE)), CONTENT_TIMEOUT_MS),
        )

        // Back to Home: Continue cleared and FreeCell stats updated to 1/1.
        device.wait(Until.findObject(By.text(BACK_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Home did not return",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Continue should be cleared after FreeCell win",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(CONTINUE_BUTTON)) == null },
        )
        assertModeCardShowsRatio(device, FREECELL_MODE, "1/1")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun pyramid_kingRemoval_pairToThirteen_selectionToggle_andUndo() {
        val stockCards = listOf(Card(Suit.DIAMONDS, Rank.THREE), Card(Suit.CLUBS, Rank.TWO))
        val fixture = SolitaireE2eFixtures.pyramidPlayableFixture(relaxed = true, stockCards = stockCards)
        val (device, _, packageName) = launchSeededGame(fixture)

        // Single King removes on one tap; Undo brings it back.
        device.wait(Until.findObject(By.desc("King of Hearts, face up")), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Tapping exposed King did not remove it",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("King of Hearts, face up")) == null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )
        device.findObject(By.text(UNDO_BUTTON))!!.click()
        assertTrue(
            "Undo did not restore King of Hearts",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("King of Hearts, face up")) != null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )

        // Select and deselect Queen of Spades without spending a move.
        val queen = waitFind(device, By.desc("Queen of Spades, face up"), CONTENT_TIMEOUT_MS)!!
        queen.click()
        assertTrue(
            "Tapping Queen of Spades did not mark it selected",
            pollUntil(CONTENT_TIMEOUT_MS) {
                isNodeSelected(device.findObject(By.desc("Queen of Spades, face up")))
            },
        )
        waitFind(device, By.desc("Queen of Spades, face up"), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Tapping selected Queen again did not deselect it",
            pollUntil(CONTENT_TIMEOUT_MS) {
                !isNodeSelected(device.findObject(By.desc("Queen of Spades, face up")))
            },
        )
        assertNotNull("Selection toggle must not increment moves", device.findObject(By.text("Moves: 0")))

        // Pair Queen (12) + Ace (1) = 13 -> removes both; Undo restores both.
        device.findObject(By.desc("Queen of Spades, face up"))!!.click()
        device.findObject(By.desc("Ace of Clubs, face up"))!!.click()
        assertTrue(
            "Pairing Queen and Ace did not remove both cards",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Queen of Spades, face up")) == null &&
                    device.findObject(By.desc("Ace of Clubs, face up")) == null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )
        device.findObject(By.text(UNDO_BUTTON))!!.click()
        assertTrue(
            "Undo did not restore removed Queen + Ace pair",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Queen of Spades, face up")) != null &&
                    device.findObject(By.desc("Ace of Clubs, face up")) != null &&
                    device.findObject(By.text("Moves: 0")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun pyramid_relaxedStockRecycle_andOriginalSinglePassNoRecycle() {
        // Relaxed mode: draw both cards then recycle waste back into stock.
        val relaxedFixture =
            SolitaireE2eFixtures.pyramidPlayableFixture(
                relaxed = true,
                stockCards = listOf(Card(Suit.DIAMONDS, Rank.THREE), Card(Suit.CLUBS, Rank.TWO)),
            )
        val (device, _, _) = launchSeededGame(relaxedFixture)
        device.wait(Until.findObject(By.desc("Stock, 2 cards left")), CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.desc("Stock, 1 card left")), CONTENT_TIMEOUT_MS)!!.click()
        val recycle = device.wait(Until.findObject(By.desc(PASSES_UNLIMITED_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Relaxed Pyramid empty stock did not offer Unlimited passes", recycle)
        recycle!!.click()
        assertTrue(
            "Relaxed Pyramid recycle did not refill stock and empty waste",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 2 cards left")) != null &&
                    device.findObject(By.desc(EMPTY_WASTE_DESC)) != null &&
                    device.findObject(By.text("Moves: 3")) != null
            },
        )

        // Original mode: drawing the sole stock card leaves Empty stock and refuses recycle.
        val originalFixture =
            SolitaireE2eFixtures.pyramidPlayableFixture(
                relaxed = false,
                stockCards = listOf(Card(Suit.DIAMONDS, Rank.THREE)),
            )
        val (origDevice, _, packageName) = launchSeededGame(originalFixture)
        origDevice.wait(Until.findObject(By.desc("Stock, 1 card left")), CONTENT_TIMEOUT_MS)!!.click()
        val emptyStock = origDevice.wait(Until.findObject(By.desc(EMPTY_STOCK_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Original Pyramid empty stock did not show Empty stock", emptyStock)
        emptyStock!!.click()
        assertNotNull("Original Pyramid must not recycle stock", origDevice.findObject(By.desc(EMPTY_STOCK_DESC)))
        assertNotNull("Blocked Pyramid recycle must not increment moves", origDevice.findObject(By.text("Moves: 1")))
        assertEquals(packageName, origDevice.currentPackageName)
    }

    @Test
    fun pyramid_clearFinalApexKing_showsWinOverlayAndUpdatesStats() {
        val fixture = SolitaireE2eFixtures.pyramidOneTapToWinFixture()
        val (device, _, packageName) = launchSeededGame(fixture)

        device.wait(Until.findObject(By.desc("King of Spades, face up")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Pyramid Win overlay did not appear after clearing apex King",
            device.wait(Until.findObject(By.text(CONGRATULATIONS_TITLE)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(BACK_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Home did not return",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Continue should be cleared after Pyramid win",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(CONTINUE_BUTTON)) == null },
        )
        assertModeCardShowsRatio(device, PYRAMID_MODE, "1/1")
        assertEquals(packageName, device.currentPackageName)
    }
}
