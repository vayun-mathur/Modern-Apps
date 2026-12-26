package com.vayunmathur.games.logicgate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for top-level navigation, progression map state, bottom tabs,
 * Game Center achievements, first-visit level brief + hint reveal, and draft persistence.
 */
@RunWith(AndroidJUnit4::class)
class NavigationAndProgressionE2eTest {
    @Test
    fun progression_showsAllFiveChapters_andLockedLevelDoesNotOpen() {
        val device = LogicGateE2eHarness.launchClean()

        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.TAGLINE)
        LogicGateE2eHarness.waitText(device, SOLVED_ZERO)
        LogicGateE2eHarness.waitText(device, CHAPTER_BASICS)
        LogicGateE2eHarness.waitText(device, PAR_ONE)

        // Tapping a locked level must keep the user on the level map.
        val lockedAnd = LogicGateE2eHarness.waitDesc(device, LOCKED_AND_DESC)
        lockedAnd.click()
        device.waitForIdle()
        assertNotNull(
            "tapping a locked level navigated away from the level map",
            device.wait(Until.findObject(By.text(LogicGateE2eHarness.TAGLINE)), LogicGateE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertNull(
            "editor unexpectedly opened for a locked level",
            device.findObject(By.desc(LogicGateE2eHarness.UNDO_DESC)),
        )

        // Scroll through all five chapters on the progression grid.
        LogicGateE2eHarness.scrollListToText(device, CHAPTER_ROUTING)
        LogicGateE2eHarness.scrollListToText(device, CHAPTER_ARITHMETIC)
        LogicGateE2eHarness.scrollListToText(device, CHAPTER_MEMORY)
        LogicGateE2eHarness.scrollListToText(device, CHAPTER_CPU)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun bottomBar_switchesBetweenComputerAndSandbox_showsEmptySandbox() {
        val device = LogicGateE2eHarness.launchClean()

        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_TAGLINE)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_EMPTY)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.NEW_COMPONENT)

        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.COMPUTER_TAB)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.TAGLINE)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun gameCenter_opensFromComputerAndSandbox_listsAchievements() {
        val device = LogicGateE2eHarness.launchClean()

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BADGES_DESC)
        LogicGateE2eHarness.waitText(device, GAME_CENTER_TITLE)
        LogicGateE2eHarness.waitText(device, ACHIEVEMENT_FIRST_LIGHT)
        LogicGateE2eHarness.waitText(device, ACHIEVEMENT_GATEKEEPER)

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BACK_DESC)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.TAGLINE)

        LogicGateE2eHarness.switchToTab(device, LogicGateE2eHarness.SANDBOX_TAB)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_TAGLINE)
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BADGES_DESC)
        LogicGateE2eHarness.waitText(device, GAME_CENTER_TITLE)

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BACK_DESC)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SANDBOX_TAGLINE)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun levelBrief_autoOpensFirstVisit_revealsHint_andDraftPersistsAcrossReopen() {
        val device = LogicGateE2eHarness.launchClean()

        // First visit to NOT automatically opens BriefSheet.
        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.FIRST_LEVEL)
        LogicGateE2eHarness.waitText(device, NOT_BRIEF_UNLOCKS)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.SHOW_HINT)
        assertNull("hint should stay hidden until requested", device.findObject(By.text(NOT_HINT)))

        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.SHOW_HINT)
        LogicGateE2eHarness.waitText(device, NOT_HINT)

        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.START_BUILDING).click()
        device.wait(Until.gone(By.text(LogicGateE2eHarness.START_BUILDING)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)
        LogicGateE2eHarness.waitDesc(device, LogicGateE2eHarness.UNDO_DESC)

        // Place a NAND and leave back to the level map.
        LogicGateE2eHarness.placeChipViaSheet(device, "NAND")
        LogicGateE2eHarness.waitCost(device, 1)
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate")

        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.BACK_DESC)
        LogicGateE2eHarness.waitText(device, LogicGateE2eHarness.TAGLINE)

        // Re-opening NOT skips the auto-brief and restores the persisted draft.
        LogicGateE2eHarness.clickText(device, LogicGateE2eHarness.FIRST_LEVEL)
        LogicGateE2eHarness.waitDesc(device, LogicGateE2eHarness.UNDO_DESC)
        assertNull(
            "brief sheet should not auto-open on a repeat visit",
            device.wait(Until.findObject(By.text(LogicGateE2eHarness.START_BUILDING)), 1_500L),
        )
        LogicGateE2eHarness.waitCost(device, 1, "saved draft cost did not persist across reopen")
        LogicGateE2eHarness.waitBoardDescContains(device, "1 gate", "saved draft gate did not persist")

        // The Level brief top-bar button still opens BriefSheet on demand.
        LogicGateE2eHarness.clickDesc(device, LogicGateE2eHarness.LEVEL_BRIEF_DESC)
        LogicGateE2eHarness.waitText(device, NOT_BRIEF_UNLOCKS)
        LogicGateE2eHarness.scrollSheetToText(device, LogicGateE2eHarness.START_BUILDING).click()
        device.wait(Until.gone(By.text(LogicGateE2eHarness.START_BUILDING)), LogicGateE2eHarness.SHORT_TIMEOUT_MS)
        assertEquals(LogicGateE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        private const val SOLVED_ZERO = "Solved: 0 / 28"
        private const val PAR_ONE = "Par 1"
        private const val LOCKED_AND_DESC = "AND, Locked"
        private const val CHAPTER_BASICS = "Basics"
        private const val CHAPTER_ROUTING = "Routing & buses"
        private const val CHAPTER_ARITHMETIC = "Arithmetic"
        private const val CHAPTER_MEMORY = "Memory"
        private const val CHAPTER_CPU = "CPU"
        private const val GAME_CENTER_TITLE = "Game Center"
        private const val ACHIEVEMENT_FIRST_LIGHT = "First Light"
        private const val ACHIEVEMENT_GATEKEEPER = "Gatekeeper"
        private const val NOT_BRIEF_UNLOCKS = "Unlocks: NOT"
        private const val NOT_HINT = "Wire a into both inputs of a single NAND."
    }
}
