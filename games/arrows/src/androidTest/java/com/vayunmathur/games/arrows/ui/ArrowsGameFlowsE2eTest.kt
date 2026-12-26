package com.vayunmathur.games.arrows.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.arrows.data.ArrowsDataStore
import com.vayunmathur.games.arrows.data.MIRROR_FIRST_LEVEL
import com.vayunmathur.games.arrows.data.mirrorCountForLevel
import com.vayunmathur.games.arrows.domain.ArrowsRules
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive gameplay and progression E2E coverage for `:games:arrows`:
 * - Mode chooser menu open/dismiss
 * - Restart confirmation triggered by heart loss alone (Cancel & Confirm)
 * - Out-of-hearts game-over state + Try Again recovery
 * - Full board solve -> Board Cleared! -> Next Level progression (Level 1 -> Level 2)
 * - Mid-board progress persistence across activity relaunch
 * - Standard-tier mirror level (Level 11): redirector rendering, one-time hint dismiss, full clear -> Level 12
 */
@RunWith(AndroidJUnit4::class)
class ArrowsGameFlowsE2eTest {
    @Test
    fun modeChooser_expandAndDismissWithBack_preservesCurrentMode() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        ArrowsE2eHarness.openModeChooser(device, ArrowsE2eHarness.LEVEL_TITLE_PREFIX)
        assertNotNull(
            "Levels option missing in mode dropdown",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.MODE_LEVELS_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Daily option missing in mode dropdown",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.MODE_DAILY_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        device.pressBack()
        assertTrue(
            "mode dropdown did not close on Back",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(ArrowsE2eHarness.MODE_DAILY_LABEL)) == null
            },
        )
        assertNotNull("Level 1 should remain active after dismissing mode menu", device.findObject(By.text("Level 1")))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun restartAfterHeartLoss_cancelPreservesHearts_confirmRestoresHearts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        val puzzle = ArrowsE2eHarness.casualPuzzleFor(1)
        val fresh = ArrowsE2eHarness.freshState(puzzle)
        val blocked =
            requireNotNull(fresh.remaining.firstOrNull { ArrowsRules.isBlocked(fresh, it) }) {
                "Level 1 must have a blocked arrow"
            }

        // Lose one heart with zero arrows removed: hasProgress is true, so Restart must confirm.
        ArrowsE2eHarness.tapBlockedArrowAndWaitHeartLoss(device, blocked, puzzle.cols, "2 hearts left")

        ArrowsE2eHarness.dismissAchievementBanners(device)
        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_BUTTON)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Restart button missing" }.click()
        assertNotNull(
            "Restart confirmation dialog should appear after losing a heart",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        requireNotNull(
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.CANCEL_BUTTON)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        ) { "Cancel button missing" }.click()
        assertTrue(
            "dialog did not dismiss after Cancel",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)) == null
            },
        )
        assertTrue(
            "hearts should remain at 2 after canceling Restart",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.dismissAchievementBanners(device)
                ArrowsE2eHarness.heartsDescription(device) == "2 hearts left"
            },
        )

        // Confirm Restart restores all 3 hearts.
        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_BUTTON)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Restart button missing" }.click()
        assertNotNull(
            "Restart confirmation dialog did not reopen",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        requireNotNull(device.findObjects(By.text(ArrowsE2eHarness.RESTART_BUTTON)).lastOrNull()) {
            "Confirm Restart button missing"
        }.click()
        assertTrue(
            "hearts did not restore to 3 after confirming Restart",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.heartsDescription(device) == "3 hearts left"
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun threeBlockedTaps_triggersOutOfHearts_tryAgainResetsBoard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        val puzzle = ArrowsE2eHarness.casualPuzzleFor(1)
        val fresh = ArrowsE2eHarness.freshState(puzzle)
        val blockedPieces = fresh.remaining.filter { ArrowsRules.isBlocked(fresh, it) }
        assertTrue("Level 1 must have blocked arrows", blockedPieces.isNotEmpty())

        ArrowsE2eHarness.tapBlockedArrowAndWaitHeartLoss(
            device = device,
            piece = blockedPieces[0],
            cols = puzzle.cols,
            expectedHeartsDesc = "2 hearts left",
        )
        ArrowsE2eHarness.tapBlockedArrowAndWaitHeartLoss(
            device = device,
            piece = blockedPieces[1 % blockedPieces.size],
            cols = puzzle.cols,
            expectedHeartsDesc = "1 heart left",
        )
        ArrowsE2eHarness.tapBlockedArrowAndWaitHeartLoss(
            device = device,
            piece = blockedPieces[2 % blockedPieces.size],
            cols = puzzle.cols,
            expectedHeartsDesc = "0 hearts left",
        )

        assertNotNull(
            "Out of hearts! banner never appeared",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.OUT_OF_HEARTS)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val tryAgain =
            requireNotNull(
                device.wait(
                    Until.findObject(By.text(ArrowsE2eHarness.TRY_AGAIN_BUTTON)),
                    ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            ) { "Try Again button never appeared on failed board" }

        // Tapping a clearable arrow while failed must be ignored.
        val clearable = ArrowsRules.clearableNow(fresh).first()
        val clearableDesc = ArrowsE2eHarness.arrowDescription(clearable, puzzle.cols)
        device.findObject(By.desc(clearableDesc))?.click()
        assertNotNull(
            "clearable arrow should not clear when board is already failed",
            device.wait(Until.findObject(By.desc(clearableDesc)), ArrowsE2eHarness.SHORT_TIMEOUT_MS),
        )

        // Try Again resets the board back to 3 hearts and active play.
        tryAgain.click()
        assertTrue(
            "Try Again did not restore Level 1 after failure",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.heartsDescription(device) == "3 hearts left" &&
                    ArrowsE2eHarness.arrowDescriptions(device).size == puzzle.pieces.size &&
                    device.findObject(By.text(ArrowsE2eHarness.OUT_OF_HEARTS)) == null &&
                    device.findObject(By.text(ArrowsE2eHarness.HOW_TO_PLAY)) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun solveCasualLevel1_showsBoardCleared_nextLevelAdvancesToLevel2() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        val level1 = ArrowsE2eHarness.casualPuzzleFor(1)
        ArrowsE2eHarness.solveBoard(device, level1)

        assertNotNull(
            "Board Cleared! banner never appeared after clearing Level 1",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.BOARD_CLEARED)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val nextLevel =
            requireNotNull(
                device.wait(
                    Until.findObject(By.text(ArrowsE2eHarness.NEXT_LEVEL_BUTTON)),
                    ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            ) { "Next Level button never appeared on cleared Casual board" }
        nextLevel.click()

        assertNotNull(
            "Level 2 title never appeared after tapping Next Level",
            device.wait(Until.findObject(By.text("Level 2")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val level2Count = ArrowsE2eHarness.casualPuzzleFor(2).pieces.size
        assertTrue(
            "Level 2 board did not finish loading with $level2Count arrows and 3 hearts",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device).size == level2Count &&
                    ArrowsE2eHarness.heartsDescription(device) == "3 hearts left"
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun casualProgress_persistsAcrossActivityRelaunch() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        val puzzle = ArrowsE2eHarness.casualPuzzleFor(1)
        val clearable = ArrowsRules.clearableNow(ArrowsE2eHarness.freshState(puzzle)).first()
        val clearedDesc = ArrowsE2eHarness.arrowDescription(clearable, puzzle.cols)
        ArrowsE2eHarness.tapArrowAndWaitCleared(device, clearable, puzzle.cols)

        // Wait until DataStore actually persisted the cleared arrow before relaunching.
        assertTrue(
            "cleared arrow was not persisted to DataStore",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                runBlocking { clearable.id in ArrowsDataStore(targetContext).removedArrows.first() }
            },
        )

        ArrowsE2eHarness.launchMain(
            device = device,
            targetContext = targetContext,
            uiAutomation = instrumentation.uiAutomation,
            resetState = false,
        )

        assertNull("cleared arrow reappeared after relaunch", device.findObject(By.desc(clearedDesc)))
        assertEquals(puzzle.pieces.size - 1, ArrowsE2eHarness.arrowDescriptions(device).size)
        assertNull(
            "how-to-play prompt should stay hidden with saved progress",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.HOW_TO_PLAY)), ArrowsE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun standardDifficultyMirrorLevel11_showsRedirectorsHintDismissAndClearsToLevel12() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        ArrowsE2eHarness.resetAppState(targetContext)
        ArrowsE2eHarness.seedCasualLevel(targetContext, MIRROR_FIRST_LEVEL)
        val redirectorHintUnseen = runBlocking { !ArrowsDataStore(targetContext).redirectorHintSeen.first() }

        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = false,
                expectTitlePrefix = "Level $MIRROR_FIRST_LEVEL",
            )

        val level11 = ArrowsE2eHarness.casualPuzzleFor(MIRROR_FIRST_LEVEL)
        val expectedMirrors = mirrorCountForLevel(MIRROR_FIRST_LEVEL)
        assertTrue(
            "Level $MIRROR_FIRST_LEVEL did not render $expectedMirrors redirector(s)",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.redirectorCount(device) == expectedMirrors &&
                    ArrowsE2eHarness.arrowDescriptions(device).size == level11.pieces.size
            },
        )

        // One-time redirector hint appears if not yet dismissed; Got it hides and persists it.
        if (redirectorHintUnseen) {
            assertNotNull(
                "redirector hint should appear on first mirror board",
                device.wait(
                    Until.findObject(By.text(ArrowsE2eHarness.REDIRECTOR_HINT)),
                    ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            )
            requireNotNull(
                device.wait(
                    Until.findObject(By.text(ArrowsE2eHarness.GOT_IT_BUTTON)),
                    ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            ) { "Got it button missing for redirector hint" }.click()
            assertTrue(
                "redirector hint did not dismiss after tapping Got it",
                ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                    device.findObject(By.text(ArrowsE2eHarness.REDIRECTOR_HINT)) == null
                },
            )
        }

        // Solve Level 11 with redirector(s) and advance to Level 12.
        ArrowsE2eHarness.solveBoard(device, level11)
        assertNotNull(
            "Board Cleared! never appeared on Level $MIRROR_FIRST_LEVEL",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.BOARD_CLEARED)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.NEXT_LEVEL_BUTTON)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Next Level button missing after clearing Level $MIRROR_FIRST_LEVEL" }.click()

        assertNotNull(
            "Level ${MIRROR_FIRST_LEVEL + 1} never appeared",
            device.wait(
                Until.findObject(By.text("Level ${MIRROR_FIRST_LEVEL + 1}")),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
