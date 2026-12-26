package com.vayunmathur.games.wordmaker.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.BACKSPACE_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.BACK_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.CLOSE_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.HINT_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.LETTER_PREFIX
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.LETTER_SELECTED_STATE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.LEVEL_2_TITLE
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.NEXT_LEVEL_BUTTON
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SETTINGS_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SHUFFLE_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.SUBMIT_DESC
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.filledBoardCellCount
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.findClickableBoardCell
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.hasContentDescription
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.launchFreshOnLevel1
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.pollUntil
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.relaunchPreservingState
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.stateDescriptionOf
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.swipeWord
import com.vayunmathur.games.wordmaker.ui.WordMakerE2eHarness.tapWordAndSubmit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for letter-wheel input (both swipe and Tap-to-Spell), word submission,
 * invalid/already-found feedback, definition lookup on found cells, and level progression.
 *
 * Uses deterministic bundled levels:
 * - Level 1 (`levels/1.txt`): letters A, C, T; solutions CAT, ACT; invalid ATC.
 * - Level 2 (`levels/2.txt`): letters N, O, W; solutions WON, OWN, NOW.
 */
@RunWith(AndroidJUnit4::class)
class WordInputAndFeedbackE2eTest {

    @Test
    fun swipeSubmission_invalidSolutionAlreadyFoundAndDefinitionDialog() {
        val session = launchFreshOnLevel1()
        val device = session.device
        val inst = session.instrumentation

        assertEquals(0, filledBoardCellCount(device, LEVEL_1_LETTERS))

        // 1. Invalid word feedback: ATC is not in the bundled dictionary or Level 1 solutions.
        swipeWord(device, "ATC")
        assertTrue(
            "invalid word ATC did not announce 'ATC not in puzzle'",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "ATC not in puzzle") },
        )
        assertEquals(
            "invalid word ATC must not fill crossword cells",
            0,
            filledBoardCellCount(device, LEVEL_1_LETTERS),
        )

        // 2. Valid solution word: CAT fills its three crossword cells and announces found.
        swipeWord(device, "CAT")
        assertTrue(
            "solution word CAT did not announce found and fill crossword cells",
            pollUntil(CONTENT_TIMEOUT_MS) {
                hasContentDescription(inst, "CAT found") &&
                    filledBoardCellCount(device, LEVEL_1_LETTERS) >= 3
            },
        )

        // 3. Re-submitting an already-found solution announces 'CAT already found' and does not win.
        swipeWord(device, "CAT")
        assertTrue(
            "re-submitting CAT did not announce 'CAT already found'",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "CAT already found") },
        )
        assertNull(
            "re-submitting CAT must not complete Level 1 while ACT is still unfound",
            device.findObject(By.text(NEXT_LEVEL_BUTTON)),
        )

        // 4. Tapping a filled crossword cell opens DefinitionDialog for that word, and Close dismisses it.
        var cellC = findClickableBoardCell(device, "C")
        assertTrue(
            "found crossword cell 'C' never became clickable after flight animation",
            pollUntil(CONTENT_TIMEOUT_MS) {
                cellC = findClickableBoardCell(device, "C")
                cellC != null
            },
        )
        cellC!!.click()
        assertNotNull(
            "DefinitionDialog title 'CAT' never appeared after tapping found cell",
            device.wait(Until.findObject(By.text("CAT")), CONTENT_TIMEOUT_MS),
        )
        val close = device.wait(Until.findObject(By.text(CLOSE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Close button never appeared on DefinitionDialog", close)
        close!!.click()
        assertTrue(
            "DefinitionDialog did not dismiss after tapping Close",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(CLOSE_BUTTON)) == null },
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun swipeCompletion_advancesToLevel2_andPersistsAcrossRelaunch() {
        val session = launchFreshOnLevel1()
        val device = session.device
        val inst = session.instrumentation

        // Solve Level 1 completely: CAT + ACT.
        swipeWord(device, "CAT")
        assertTrue(
            "CAT was not credited on Level 1",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "CAT found") },
        )
        swipeWord(device, "ACT")

        // Win state: Next Level replaces the wheel (Shuffle and Hint hide on win).
        val nextLevel = device.wait(Until.findObject(By.text(NEXT_LEVEL_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Next Level button never appeared after solving Level 1", nextLevel)
        assertTrue(
            "Shuffle should hide once Level 1 is won",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.desc(SHUFFLE_DESC)) == null },
        )
        assertNull("Hint should hide once Level 1 is won", device.findObject(By.desc(HINT_DESC)))

        // Advance to Level 2 (levels/2.txt: N, O, W; solutions WON, OWN, NOW).
        nextLevel!!.click()
        assertNotNull(
            "top bar did not advance to Level 2",
            device.wait(Until.findObject(By.text(LEVEL_2_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Shuffle did not reappear on Level 2",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )
        for (letter in LEVEL_2_LETTERS) {
            assertNotNull(
                "Level 2 wheel tile Letter $letter never appeared",
                device.wait(Until.findObject(By.desc("$LETTER_PREFIX$letter")), CONTENT_TIMEOUT_MS),
            )
        }

        // Solve WON on Level 2 and verify both Level 2 and found word persist across relaunch.
        swipeWord(device, "WON")
        assertTrue(
            "WON was not credited on Level 2",
            pollUntil(CONTENT_TIMEOUT_MS) {
                hasContentDescription(inst, "WON found") &&
                    filledBoardCellCount(device, LEVEL_2_LETTERS) >= 3
            },
        )

        relaunchPreservingState(session)
        assertNotNull(
            "relaunch did not restore Level 2",
            device.wait(Until.findObject(By.text(LEVEL_2_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "relaunch did not restore filled cells for WON on Level 2",
            pollUntil(CONTENT_TIMEOUT_MS) { filledBoardCellCount(device, LEVEL_2_LETTERS) >= 3 },
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun tapToSpellMode_selectBackspaceDeselectAndSubmitCompletesLevel1() {
        val session = launchFreshOnLevel1()
        val device = session.device
        val inst = session.instrumentation

        // Enable Tap to Spell in Settings and return to Level 1.
        val settings = device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Settings action never appeared", settings)
        settings!!.click()
        val tapToggle = device.wait(Until.findObject(By.text(TAP_TO_SPELL_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Tap to Spell row never appeared in Settings", tapToggle)
        tapToggle!!.click()
        val back = device.wait(Until.findObject(By.desc(BACK_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Back button never appeared in Settings", back)
        back!!.click()
        assertNotNull(
            "board never returned after enabling Tap to Spell",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )

        // Tap C -> Backspace + Submit appear and Letter C reports Selected state.
        device.wait(Until.findObject(By.desc("${LETTER_PREFIX}C")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Backspace button never appeared after tapping first letter",
            device.wait(Until.findObject(By.desc(BACKSPACE_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Submit button never appeared after tapping first letter",
            device.wait(Until.findObject(By.desc(SUBMIT_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Letter C tile did not report Selected state",
            pollUntil(SHORT_TIMEOUT_MS) {
                stateDescriptionOf(inst, "${LETTER_PREFIX}C") == LETTER_SELECTED_STATE
            },
        )

        // Tap A -> formed word shows "CA"; tap Backspace -> drops back to "C".
        device.findObject(By.desc("${LETTER_PREFIX}A"))!!.click()
        assertNotNull(
            "formed word 'CA' never appeared",
            device.wait(Until.findObject(By.text("CA")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.desc(BACKSPACE_DESC))!!.click()
        assertTrue(
            "Backspace did not remove 'A' from 'CA'",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text("CA")) == null },
        )
        assertNotNull("Submit should remain while 'C' is still selected", device.findObject(By.desc(SUBMIT_DESC)))

        // Tapping the last selected tile (C) deselects it and hides Backspace/Submit.
        device.findObject(By.desc("${LETTER_PREFIX}C"))!!.click()
        assertTrue(
            "Submit and Backspace should disappear once selection is empty",
            pollUntil(SHORT_TIMEOUT_MS) {
                device.findObject(By.desc(SUBMIT_DESC)) == null &&
                    device.findObject(By.desc(BACKSPACE_DESC)) == null
            },
        )

        // Submit invalid word ATC via Tap-to-Spell.
        tapWordAndSubmit(device, "ATC")
        assertTrue(
            "Tap-to-Spell invalid submission ATC did not announce 'ATC not in puzzle'",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "ATC not in puzzle") },
        )

        // Submit CAT and ACT via Tap-to-Spell to win Level 1.
        tapWordAndSubmit(device, "CAT")
        assertTrue(
            "Tap-to-Spell submission CAT did not announce found",
            pollUntil(CONTENT_TIMEOUT_MS) { hasContentDescription(inst, "CAT found") },
        )
        tapWordAndSubmit(device, "ACT")
        assertNotNull(
            "Level 1 did not complete after Tap-to-Spell CAT + ACT",
            device.wait(Until.findObject(By.text(NEXT_LEVEL_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    private companion object {
        private val LEVEL_1_LETTERS = listOf("A", "C", "T")
        private val LEVEL_2_LETTERS = listOf("N", "O", "W")
        private const val TAP_TO_SPELL_LABEL = "Tap to Spell"
    }
}
