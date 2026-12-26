package com.vayunmathur.games.solitaire.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.solitaire.data.CardColorScheme
import com.vayunmathur.games.solitaire.data.SolitairePrefs
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.APP_TITLE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.BACK_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CANCEL_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONFIRM_GIVE_UP_MESSAGE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONFIRM_GIVE_UP_TITLE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.CONTINUE_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.DRAW_THREE_LABEL
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.EASY_LABEL
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.EMPTY_WASTE_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.FOUR_COLOR_DECK_TITLE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.FREECELL_MODE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.GAME_CENTER_BADGES_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.GAME_CENTER_TITLE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.GIVE_UP_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.HARD_LABEL
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.KLONDIKE_MODE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.MEDIUM_LABEL
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.NEW_GAME_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.ORIGINAL_LABEL
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.PASSES_ONE_DESC
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.PYRAMID_MODE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.RELAXED_LABEL
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.SELECT_MODE_TITLE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.SPIDER_MODE
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.STOCK_PASSES_HEADING
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.STOCK_PREFIX
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.UNDO_BUTTON
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.assertModeCardShowsRatio
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.clickDialogButton
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.clickDialogDesc
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.findToggleNode
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.launchHome
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.openModePicker
import com.vayunmathur.games.solitaire.ui.SolitaireE2eHarness.pollUntil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage for Home screen chrome, variant mode picker and config dialogs (Cancel &
 * Confirm), 4-color deck settings persistence, Game Center achievements, Give Up dialog Cancel &
 * Confirm, and Continue/resume lifecycle across variants.
 */
@RunWith(AndroidJUnit4::class)
class HomeDialogsAndSettingsE2eTest {
    @Test
    fun home_freshLaunch_showsAllModesStatsCardsAndDefaultSettings() {
        val (device, _, packageName) = launchHome()

        assertNotNull("app title missing", device.wait(Until.findObject(By.text(APP_TITLE)), CONTENT_TIMEOUT_MS))
        assertNull("Continue must not show on clean prefs", device.findObject(By.text(CONTINUE_BUTTON)))
        assertNotNull("4-color deck row missing", device.findObject(By.text(FOUR_COLOR_DECK_TITLE)))
        assertModeCardShowsRatio(device, KLONDIKE_MODE, "0/0")
        assertModeCardShowsRatio(device, SPIDER_MODE, "0/0")
        assertModeCardShowsRatio(device, FREECELL_MODE, "0/0")
        assertModeCardShowsRatio(device, PYRAMID_MODE, "0/0")

        val toggle = findToggleNode(device, FOUR_COLOR_DECK_TITLE)
        assertNotNull("4-color deck toggle node missing", toggle)
        assertFalse("4-color deck should default to off", toggle!!.isChecked)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun modePickerAndConfigDialogs_cancelWithBack_leavesHomeUntouched() {
        val (device, _, packageName) = launchHome()

        // Cancel mode picker directly.
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, BACK_BUTTON)
        assertTrue(
            "Select Mode dialog did not dismiss on Back",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(SELECT_MODE_TITLE)) == null },
        )

        // Cancel Klondike config dialog.
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, KLONDIKE_MODE)
        assertNotNull(
            "Klondike config dialog did not appear",
            device.wait(Until.findObject(By.text(STOCK_PASSES_HEADING)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, STOCK_PASSES_HEADING, BACK_BUTTON)
        assertTrue(
            "Klondike config dialog did not dismiss on Back",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(STOCK_PASSES_HEADING)) == null },
        )

        // Cancel Spider config dialog.
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, SPIDER_MODE)
        assertNotNull(
            "Spider config dialog did not appear",
            device.wait(Until.findObject(By.text(EASY_LABEL)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, EASY_LABEL, BACK_BUTTON)
        assertTrue(
            "Spider config dialog did not dismiss on Back",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(EASY_LABEL)) == null },
        )

        // Cancel Pyramid config dialog.
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, PYRAMID_MODE)
        assertNotNull(
            "Pyramid config dialog did not appear",
            device.wait(Until.findObject(By.text(ORIGINAL_LABEL)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, ORIGINAL_LABEL, BACK_BUTTON)
        assertTrue(
            "Pyramid config dialog did not dismiss on Back",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(ORIGINAL_LABEL)) == null },
        )

        assertNull("no game should be started after cancelling dialogs", device.findObject(By.text(CONTINUE_BUTTON)))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun klondikeConfig_drawThreeAndOnePass_dealsConfiguredBoard() {
        val (device, _, packageName) = launchHome()

        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, KLONDIKE_MODE)
        assertNotNull(
            "Klondike config dialog did not open",
            device.wait(Until.findObject(By.text(STOCK_PASSES_HEADING)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, STOCK_PASSES_HEADING, DRAW_THREE_LABEL)
        clickDialogDesc(device, STOCK_PASSES_HEADING, PASSES_ONE_DESC)
        clickDialogButton(device, STOCK_PASSES_HEADING, NEW_GAME_BUTTON)

        val stock = device.wait(Until.findObject(By.desc("Stock, 24 cards left")), CONTENT_TIMEOUT_MS)
        assertNotNull("Klondike Draw 3 board did not deal 24 stock cards", stock)
        assertNotNull("Waste did not start empty", device.findObject(By.desc(EMPTY_WASTE_DESC)))
        assertNotNull("Moves counter should start at 0", device.findObject(By.text("Moves: 0")))

        // Draw once: Draw 3 must pull 3 cards (24 -> 21).
        stock!!.click()
        assertTrue(
            "Draw 3 did not draw 3 cards from stock",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 21 cards left")) != null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun spiderConfig_mediumTwoSuits_andPyramidConfig_originalAndRelaxed_dealCleanly() {
        val (device, _, packageName) = launchHome()

        // Spider Medium (2 suits).
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, SPIDER_MODE)
        assertNotNull(
            "Spider config options missing",
            device.wait(Until.findObject(By.text(MEDIUM_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Spider Easy option missing", device.findObject(By.text(EASY_LABEL)))
        assertNotNull("Spider Hard option missing", device.findObject(By.text(HARD_LABEL)))
        clickDialogButton(device, MEDIUM_LABEL, MEDIUM_LABEL)
        clickDialogButton(device, MEDIUM_LABEL, NEW_GAME_BUTTON)
        assertNotNull(
            "Spider completed counter missing",
            device.wait(Until.findObject(By.text("Completed: 0/8")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Spider stock deals counter missing",
            device.wait(Until.findObject(By.desc("Deal from stock, 5 deals left")), CONTENT_TIMEOUT_MS),
        )

        // Return home, deal Pyramid Original.
        device.pressBack()
        assertNotNull("Home not restored", device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS))
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, PYRAMID_MODE)
        clickDialogButton(device, ORIGINAL_LABEL, ORIGINAL_LABEL)
        clickDialogButton(device, ORIGINAL_LABEL, NEW_GAME_BUTTON)
        assertNotNull(
            "Pyramid Original stock missing",
            device.wait(Until.findObject(By.desc("Stock, 24 cards left")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Pyramid waste not empty", device.findObject(By.desc(EMPTY_WASTE_DESC)))

        // Return home, deal Pyramid Relaxed.
        device.pressBack()
        assertNotNull("Home not restored", device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS))
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, PYRAMID_MODE)
        clickDialogButton(device, RELAXED_LABEL, RELAXED_LABEL)
        clickDialogButton(device, RELAXED_LABEL, NEW_GAME_BUTTON)
        assertNotNull(
            "Pyramid Relaxed stock missing",
            device.wait(Until.findObject(By.desc("Stock, 24 cards left")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun fourColorDeckSetting_togglesAndPersistsAcrossRelaunch() {
        val (device, targetContext, _) = launchHome()

        // Toggle ON and verify both UI state and persisted prefs.
        val row = device.wait(Until.findObject(By.text(FOUR_COLOR_DECK_TITLE)), CONTENT_TIMEOUT_MS)
        assertNotNull("4-color deck row missing", row)
        row!!.click()
        assertTrue(
            "4-color deck toggle did not flip ON",
            pollUntil(CONTENT_TIMEOUT_MS) {
                findToggleNode(device, FOUR_COLOR_DECK_TITLE)?.isChecked == true &&
                    SolitairePrefs(targetContext).getCardColorScheme() == CardColorScheme.FOUR_COLOUR
            },
        )

        // Relaunch without clearing prefs: setting must stay ON.
        val (relaunchDevice, relaunchContext, _) = launchHome(clearPrefs = false)
        assertTrue(
            "4-color deck did not persist ON across relaunch",
            pollUntil(CONTENT_TIMEOUT_MS) {
                findToggleNode(relaunchDevice, FOUR_COLOR_DECK_TITLE)?.isChecked == true
            },
        )

        // Toggle OFF and verify persistence again.
        relaunchDevice.findObject(By.text(FOUR_COLOR_DECK_TITLE))!!.click()
        assertTrue(
            "4-color deck toggle did not flip OFF",
            pollUntil(CONTENT_TIMEOUT_MS) {
                findToggleNode(relaunchDevice, FOUR_COLOR_DECK_TITLE)?.isChecked == false &&
                    SolitairePrefs(relaunchContext).getCardColorScheme() == CardColorScheme.TWO_COLOUR
            },
        )

        val (finalDevice, _, packageName) = launchHome(clearPrefs = false)
        assertTrue(
            "4-color deck did not persist OFF across relaunch",
            pollUntil(CONTENT_TIMEOUT_MS) {
                findToggleNode(finalDevice, FOUR_COLOR_DECK_TITLE)?.isChecked == false
            },
        )
        assertEquals(packageName, finalDevice.currentPackageName)
    }

    @Test
    fun gameCenter_opensAchievementsListAndNavigatesBack() {
        val (device, _, packageName) = launchHome()

        val badgesButton = device.wait(Until.findObject(By.desc(GAME_CENTER_BADGES_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Game Center top-bar button missing", badgesButton)
        badgesButton!!.click()

        assertNotNull(
            "Game Center screen title never appeared",
            device.wait(Until.findObject(By.text(GAME_CENTER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "First Victory achievement missing",
            device.wait(Until.findObject(By.text("First Victory")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Klondike achievement missing", device.findObject(By.text("Klondike King")))
        assertNotNull("Spider achievement missing", device.findObject(By.text("Spider Slayer")))

        val backButton =
            device.wait(Until.findObject(By.pkg(packageName).desc(BACK_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Game Center Back navigation button missing", backButton)
        backButton!!.click()
        assertNotNull(
            "Home screen did not return from Game Center",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun giveUpDialog_cancelKeepsBoard_confirmRecordsLossAndClearsContinue() {
        val (device, _, packageName) = launchHome()

        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, FREECELL_MODE)
        assertNotNull(
            "FreeCell board did not open",
            device.wait(Until.findObject(By.desc("Empty free cell 1")), CONTENT_TIMEOUT_MS),
        )

        // Open Give Up dialog and Cancel: must stay on the active board.
        device.findObject(By.text(GIVE_UP_BUTTON))!!.click()
        assertNotNull(
            "Give Up confirmation title missing",
            device.wait(Until.findObject(By.text(CONFIRM_GIVE_UP_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Give Up confirmation body missing", device.findObject(By.text(CONFIRM_GIVE_UP_MESSAGE)))
        clickDialogButton(device, CONFIRM_GIVE_UP_TITLE, CANCEL_BUTTON)
        assertTrue(
            "Give Up dialog did not close on Cancel",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(CONFIRM_GIVE_UP_TITLE)) == null },
        )
        assertNotNull("Board vanished after cancelling Give Up", device.findObject(By.desc("Empty free cell 1")))

        // Open Give Up dialog and Confirm: must return Home, clear Continue, and record 0/1.
        device.findObject(By.text(GIVE_UP_BUTTON))!!.click()
        assertNotNull(
            "Give Up confirmation title did not reopen",
            device.wait(Until.findObject(By.text(CONFIRM_GIVE_UP_TITLE)), CONTENT_TIMEOUT_MS),
        )
        clickDialogButton(device, CONFIRM_GIVE_UP_TITLE, GIVE_UP_BUTTON)
        assertNotNull(
            "Home screen did not appear after confirming Give Up",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Continue button still shown after giving up",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(CONTINUE_BUTTON)) == null },
        )
        assertModeCardShowsRatio(device, FREECELL_MODE, "0/1")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun midGameBack_showsContinueAndResumesExactBoard_thenNewGameReplacesActiveGame() {
        val (device, _, packageName) = launchHome()

        // Deal Klondike and make one draw.
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, KLONDIKE_MODE)
        clickDialogButton(device, STOCK_PASSES_HEADING, NEW_GAME_BUTTON)
        val stock = device.wait(Until.findObject(By.descContains(STOCK_PREFIX)), CONTENT_TIMEOUT_MS)
        assertNotNull("Klondike stock missing", stock)
        stock!!.click()
        assertTrue(
            "Stock draw did not apply",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("Stock, 23 cards left")) != null &&
                    device.findObject(By.text("Moves: 1")) != null
            },
        )

        // Back to Home: Continue appears and resumes the exact state.
        device.pressBack()
        val continueBtn = device.wait(Until.findObject(By.text(CONTINUE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Continue button did not appear after leaving active game", continueBtn)
        continueBtn!!.click()
        assertNotNull(
            "Resumed board lost stock count",
            device.wait(Until.findObject(By.desc("Stock, 23 cards left")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Resumed board lost move count", device.findObject(By.text("Moves: 1")))
        assertNotNull("Undo missing on resumed board", device.findObject(By.text(UNDO_BUTTON)))

        // Back to Home and start a New Game in FreeCell: replaces active Klondike game.
        device.pressBack()
        assertNotNull("Home not shown", device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS))
        openModePicker(device)
        clickDialogButton(device, SELECT_MODE_TITLE, FREECELL_MODE)
        assertNotNull(
            "FreeCell board did not replace Klondike",
            device.wait(Until.findObject(By.desc("Empty free cell 1")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Fresh FreeCell game should start at Moves: 0", device.findObject(By.text("Moves: 0")))

        device.pressBack()
        assertModeCardShowsRatio(device, KLONDIKE_MODE, "0/1")
        assertModeCardShowsRatio(device, FREECELL_MODE, "0/1")
        assertEquals(packageName, device.currentPackageName)
    }
}
