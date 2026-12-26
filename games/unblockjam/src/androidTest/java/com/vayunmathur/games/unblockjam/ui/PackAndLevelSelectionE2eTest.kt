package com.vayunmathur.games.unblockjam.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.BOARD_UNDO
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.CONTENT_TIMEOUT_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DAILY_CHALLENGE_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DAILY_REMINDER_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.DESC_BADGES
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.EFFECT_TIMEOUT_MS
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.LARGER_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.LARGEST_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.LARGE_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.LEVEL_SELECT_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.ORIGINAL_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.PACK_SELECT_TITLE
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.WALLS_III_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.WALLS_II_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.WALLS_I_PACK_NAME
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.findBlock
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.isButtonTextEnabled
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.isControlEnabled
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.launchCleanApp
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.nextLevelButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.openLevel
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.openPack
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.previousLevelButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.readMoveCount
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.readPuzzleNumber
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.scrollToFindText
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.swipeBlockByCells
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.topBarBackButton
import com.vayunmathur.games.unblockjam.ui.UnblockJamE2eHarness.waitUntil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage of pack/difficulty selection, level grid navigation,
 * variant boards (walls and 7x7+ sizes), LevelPickerBox stepping, and back
 * navigation.
 */
@RunWith(AndroidJUnit4::class)
class PackAndLevelSelectionE2eTest {
    @Test
    fun packList_showsDailyCard_topBarActions_andAllSevenPacks() {
        val session = launchCleanApp()
        val device = session.device

        assertNotNull(
            "Daily Challenge card missing on Pack Select",
            device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "fresh Daily Challenge card should show 0/5 progress",
            device.wait(Until.findObject(By.text("0/5")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Daily reminder bell button missing in top bar",
            device.wait(Until.findObject(By.desc(DAILY_REMINDER_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Game Center badges button missing in top bar",
            device.wait(Until.findObject(By.desc(DESC_BADGES)), CONTENT_TIMEOUT_MS),
        )

        val expectedPacks =
            listOf(
                ORIGINAL_PACK_NAME,
                WALLS_I_PACK_NAME,
                WALLS_II_PACK_NAME,
                WALLS_III_PACK_NAME,
                LARGE_PACK_NAME,
                LARGER_PACK_NAME,
                LARGEST_PACK_NAME,
            )
        for (packName in expectedPacks) {
            assertNotNull(
                "expected pack '$packName' to be present in Pack Select list",
                scrollToFindText(device, packName),
            )
        }
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun selectPackAndLevel_showsExactBoard_andTopBarBackReturnsToPackSelect() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, ORIGINAL_PACK_NAME)
        assertNotNull("tile 2 missing in Original Pack", device.findObject(By.text("2")))
        assertNotNull("tile 3 missing in Original Pack", device.findObject(By.text("3")))

        openLevel(device, 2)
        assertEquals(2, readPuzzleNumber(device))
        assertEquals(0, readMoveCount(device))
        assertNotNull(
            "par readout missing for Original Pack puzzle 2",
            device.wait(Until.findObject(By.text("Best \u2013 \u00B7 Par 3")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(findBlock(device, "Target block, 2 by 1, at row 2, column 1"))
        assertNotNull(findBlock(device, "Block, 1 by 2, at row 1, column 3"))
        assertNotNull(findBlock(device, "Block, 2 by 1, at row 3, column 2"))

        val gameBack = topBarBackButton(device)
        assertNotNull("top-bar Back button missing on Game screen", gameBack)
        gameBack!!.click()
        assertNotNull(
            "top-bar Back did not return to Puzzle Select",
            device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )

        val levelBack = topBarBackButton(device)
        assertNotNull("top-bar Back button missing on Puzzle Select", levelBack)
        levelBack!!.click()
        assertNotNull(
            "top-bar Back did not return to Pack Select",
            device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun wallsPack_rendersFixedWall_andWallCannotMove() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, WALLS_I_PACK_NAME)
        openLevel(device, 1)

        assertNotNull(
            "par readout missing for Walls I puzzle 1",
            device.wait(Until.findObject(By.text("Best \u2013 \u00B7 Par 8")), CONTENT_TIMEOUT_MS),
        )
        val wallDesc = "Wall, 1 by 1, at row 1, column 6"
        val wall = device.wait(Until.findObject(By.desc(wallDesc)), CONTENT_TIMEOUT_MS)
        assertNotNull("fixed wall node missing on Walls I puzzle 1", wall)

        swipeBlockByCells(session, wall!!, deltaCols = -1, deltaRows = 0)
        swipeBlockByCells(session, findBlock(device, wallDesc)!!, deltaCols = 0, deltaRows = 1)

        assertNotNull("fixed wall moved after drag attempt", findBlock(device, wallDesc))
        assertEquals(0, readMoveCount(device))
        val undo = device.findObject(By.text(BOARD_UNDO))
        assertNotNull("Undo button missing on Walls I board", undo)
        assertFalse("Undo should remain disabled after dragging a fixed wall", isButtonTextEnabled(device, BOARD_UNDO))
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun largePack_opensSevenBySevenBoard() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, LARGE_PACK_NAME)
        openLevel(device, 1)

        assertEquals(1, readPuzzleNumber(device))
        assertEquals(0, readMoveCount(device))
        assertNotNull(
            "par readout missing for Large Pack puzzle 1",
            device.wait(Until.findObject(By.text("Best \u2013 \u00B7 Par 3")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "7x7 target block missing on Large Pack puzzle 1",
            device.wait(
                Until.findObject(By.desc("Target block, 2 by 1, at row 2, column 5")),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }

    @Test
    fun levelPickerArrows_stepForwardAndBackward_andDisableAtFirstPuzzle() {
        val session = launchCleanApp()
        val device = session.device

        openPack(device, ORIGINAL_PACK_NAME)
        openLevel(device, 1)

        val prevAtOne = previousLevelButton(device)
        val nextAtOne = nextLevelButton(device)
        assertNotNull("previous-level arrow missing in LevelPickerBox", prevAtOne)
        assertNotNull("next-level arrow missing in LevelPickerBox", nextAtOne)
        assertFalse("previous-level arrow must be disabled on puzzle 1", isControlEnabled(prevAtOne))
        assertTrue("next-level arrow must be enabled on puzzle 1", isControlEnabled(nextAtOne))

        nextAtOne!!.click()
        assertTrue(
            "next-level arrow did not advance to puzzle 2",
            waitUntil(EFFECT_TIMEOUT_MS) { readPuzzleNumber(device) == 2 },
        )
        assertNotNull(
            "puzzle 2 layout did not load",
            device.wait(Until.findObject(By.desc("Block, 2 by 1, at row 3, column 2")), CONTENT_TIMEOUT_MS),
        )
        assertTrue("previous-level arrow should enable on puzzle 2", isControlEnabled(previousLevelButton(device)))

        nextLevelButton(device)!!.click()
        assertTrue(
            "next-level arrow did not advance to puzzle 3",
            waitUntil(EFFECT_TIMEOUT_MS) { readPuzzleNumber(device) == 3 },
        )
        assertNotNull(
            "puzzle 3 par readout did not load",
            device.wait(Until.findObject(By.text("Best \u2013 \u00B7 Par 4")), CONTENT_TIMEOUT_MS),
        )

        previousLevelButton(device)!!.click()
        assertTrue(
            "previous-level arrow did not step back to puzzle 2",
            waitUntil(EFFECT_TIMEOUT_MS) { readPuzzleNumber(device) == 2 },
        )

        previousLevelButton(device)!!.click()
        assertTrue(
            "previous-level arrow did not step back to puzzle 1",
            waitUntil(EFFECT_TIMEOUT_MS) { readPuzzleNumber(device) == 1 },
        )
        assertFalse(
            "previous-level arrow should disable again on puzzle 1",
            isControlEnabled(previousLevelButton(device)),
        )
        assertEquals(session.packageName, device.currentPackageName)
    }
}
