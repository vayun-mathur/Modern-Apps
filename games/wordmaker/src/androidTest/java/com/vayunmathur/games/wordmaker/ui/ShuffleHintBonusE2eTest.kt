package com.vayunmathur.games.wordmaker.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.BONUS_WORDS_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.CLOSE_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.HINT_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.HINT_DIALOG_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.NO_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHUFFLE_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.YES_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.filledBoardCellCount
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.hasContentDescription
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.isControlEnabled
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.launchFreshOnLevel1
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.pollUntil
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.stateDescriptionOf
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.swipeWord
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.wheelTileCenters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for Shuffle, Hint (confirm/cancel/reveal/cooldown), and Bonus Words
 * (disabled state, valid bonus submission, duplicate feedback, dialog listing, and definitions).
 *
 * Level 1 (`levels/1.txt`) has wheel letters A, C, T, solution words CAT/ACT, and
 * deterministic bundled-dictionary bonus word TAC.
 */
@RunWith(AndroidJUnit4::class)
class ShuffleHintBonusE2eTest {
    @Test
    fun shuffle_permutesWheelTilePositions_keepsAllLettersAndBoard() {
        val session = launchFreshOnLevel1()
        val device = session.device

        val initialCenters = wheelTileCenters(device, LEVEL_1_LETTERS)
        val shuffle = device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Shuffle button never appeared", shuffle)
        shuffle!!.click()

        assertTrue(
            "tapping Shuffle did not move any wheel tile from $initialCenters",
            pollUntil(SHORT_TIMEOUT_MS) { wheelTileCenters(device, LEVEL_1_LETTERS) != initialCenters },
        )
        val afterFirst = wheelTileCenters(device, LEVEL_1_LETTERS)

        device.findObject(By.desc(SHUFFLE_DESC))!!.click()
        assertTrue(
            "second Shuffle did not permute wheel tiles from $afterFirst",
            pollUntil(SHORT_TIMEOUT_MS) { wheelTileCenters(device, LEVEL_1_LETTERS) != afterFirst },
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun hint_cancelLeavesBoardUnchanged_confirmRevealsCellAndStartsCooldown() {
        val session = launchFreshOnLevel1()
        val device = session.device
        val inst = session.instrumentation

        val hintButton = device.wait(Until.findObject(By.desc(HINT_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Hint button never appeared on Level 1", hintButton)
        assertTrue("Hint button should start enabled", isControlEnabled(hintButton))
        assertEquals(0, filledBoardCellCount(device, LEVEL_1_LETTERS))

        // Open hint confirmation dialog and cancel with No.
        hintButton!!.click()
        assertNotNull(
            "Hint confirmation dialog never appeared",
            device.wait(Until.findObject(By.text(HINT_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val noButton = device.wait(Until.findObject(By.text(NO_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("No button missing from hint confirmation dialog", noButton)
        noButton!!.click()
        assertTrue(
            "Hint dialog did not dismiss after tapping No",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(HINT_DIALOG_TITLE)) == null },
        )
        assertEquals(
            "cancelling hint must not reveal any crossword cell",
            0,
            filledBoardCellCount(device, LEVEL_1_LETTERS),
        )
        assertTrue(
            "Hint button should remain enabled after cancelling",
            isControlEnabled(device.findObject(By.desc(HINT_DESC))),
        )

        // Open hint dialog again and confirm with Yes -> reveals a cell and enters 30s cooldown.
        device.findObject(By.desc(HINT_DESC))!!.click()
        assertNotNull(
            "Hint confirmation dialog never reopened",
            device.wait(Until.findObject(By.text(HINT_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val yesButton = device.wait(Until.findObject(By.text(YES_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Yes button missing from hint confirmation dialog", yesButton)
        yesButton!!.click()

        assertTrue(
            "confirming hint did not reveal any letter on the crossword board",
            pollUntil(CONTENT_TIMEOUT_MS) { filledBoardCellCount(device, LEVEL_1_LETTERS) >= 1 },
        )
        assertTrue(
            "Hint button did not enter cooldown (disabled with Available-in state)",
            pollUntil(SHORT_TIMEOUT_MS) {
                val btn = device.findObject(By.desc(HINT_DESC))
                val state = stateDescriptionOf(inst, HINT_DESC)
                btn != null && !isControlEnabled(btn) && state != null && state.startsWith(COOLDOWN_PREFIX)
            },
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun bonusWords_disabledInitially_foundAndDuplicateFeedback_opensDialogAndDefinition() {
        val session = launchFreshOnLevel1()
        val device = session.device
        val inst = session.instrumentation

        // Initially no bonus words have been found -> Bonus Words button is disabled.
        val bonusBefore = device.wait(Until.findObject(By.desc(BONUS_WORDS_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Bonus Words button never appeared", bonusBefore)
        assertFalse(
            "Bonus Words button should be disabled before any bonus word is found",
            isControlEnabled(bonusBefore),
        )

        // Swipe deterministic Level 1 bonus word TAC.
        swipeWord(device, "TAC")
        assertTrue(
            "bonus word TAC did not announce addition and enable Bonus Words button",
            pollUntil(CONTENT_TIMEOUT_MS) {
                hasContentDescription(inst, "TAC added to bonus words") &&
                    isControlEnabled(device.findObject(By.desc(BONUS_WORDS_DESC))) &&
                    stateDescriptionOf(inst, BONUS_WORDS_DESC) == BONUS_ONE_TITLE
            },
        )
        assertNotNull(
            "Bonus Words badge '1' never appeared",
            device.wait(Until.findObject(By.text("1")), SHORT_TIMEOUT_MS),
        )

        // Re-swiping TAC announces 'TAC already found' and keeps the count at 1.
        swipeWord(device, "TAC")
        assertTrue(
            "re-submitting bonus word TAC did not announce 'TAC already found'",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "TAC already found") },
        )
        assertEquals(
            "duplicate bonus word must not increment bonus count",
            BONUS_ONE_TITLE,
            stateDescriptionOf(inst, BONUS_WORDS_DESC),
        )

        // Open BonusWordsDialog -> shows title 'Bonus Word (1)' and row 'TAC'.
        device.findObject(By.desc(BONUS_WORDS_DESC))!!.click()
        assertNotNull(
            "BonusWordsDialog title 'Bonus Word (1)' never appeared",
            device.wait(Until.findObject(By.text(BONUS_ONE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val tacRow = device.wait(Until.findObject(By.text("TAC")), CONTENT_TIMEOUT_MS)
        assertNotNull("TAC row never appeared in BonusWordsDialog", tacRow)

        // Tap TAC -> opens DefinitionDialog over BonusWordsDialog, then Close dismisses both dialogs.
        tacRow!!.click()
        assertTrue(
            "DefinitionDialog did not open for TAC",
            pollUntil(CONTENT_TIMEOUT_MS) {
                val closeButtons = device.findObjects(By.text(CLOSE_BUTTON))
                val definitionWindowActive =
                    device.findObject(By.text(BONUS_ONE_TITLE)) == null || closeButtons.size >= 2
                definitionWindowActive && closeButtons.isNotEmpty() && device.findObject(By.text("TAC")) != null
            },
        )
        device.findObjects(By.text(CLOSE_BUTTON)).last().click()
        assertNotNull(
            "BonusWordsDialog did not return after dismissing DefinitionDialog",
            device.wait(Until.findObject(By.text(BONUS_ONE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text(CLOSE_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "BonusWordsDialog did not close back to the board",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(BONUS_ONE_TITLE)) == null },
        )
        assertNotNull(
            "board did not remain visible after closing BonusWordsDialog",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    private companion object {
        private val LEVEL_1_LETTERS = listOf("A", "C", "T")
        private const val COOLDOWN_PREFIX = "Available in "
        private const val BONUS_ONE_TITLE = "Bonus Word (1)"
    }
}
