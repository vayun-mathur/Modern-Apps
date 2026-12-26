package com.vayunmathur.games.arrows.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.arrows.data.ArrowsDataStore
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
 * Effect tests: deterministic clearable and blocked arrow taps must mutate observable board and
 * hearts state, raise the one-time heart hint once, and respond faithfully to Restart dialog
 * Cancel vs Confirm.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun tapClearableArrow_removesArrowAndPreservesHearts() {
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
        val initialArrows = ArrowsE2eHarness.arrowDescriptions(device)
        assertEquals(puzzle.pieces.size, initialArrows.size)
        assertEquals("3 hearts left", ArrowsE2eHarness.heartsDescription(device))

        val clearable = ArrowsRules.clearableNow(ArrowsE2eHarness.freshState(puzzle)).first()
        ArrowsE2eHarness.tapArrowAndWaitCleared(device, clearable, puzzle.cols)

        val afterArrows = ArrowsE2eHarness.arrowDescriptions(device)
        assertEquals(puzzle.pieces.size - 1, afterArrows.size)
        assertEquals("3 hearts left", ArrowsE2eHarness.heartsDescription(device))
        assertNull(
            "how-to-play prompt should hide once progress exists",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.HOW_TO_PLAY)), ArrowsE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tapBlockedArrow_decrementsHeartsAndShowsHeartHintOnce() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val heartHintUnseen = runBlocking { !ArrowsDataStore(targetContext).heartHintSeen.first() }
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        val puzzle = ArrowsE2eHarness.casualPuzzleFor(1)
        val fresh = ArrowsE2eHarness.freshState(puzzle)
        val blocked =
            requireNotNull(fresh.remaining.firstOrNull { ArrowsRules.isBlocked(fresh, it) }) {
                "Level 1 must have at least one blocked arrow"
            }

        ArrowsE2eHarness.tapBlockedArrowAndWaitHeartLoss(device, blocked, puzzle.cols, "2 hearts left")
        assertEquals(puzzle.pieces.size, ArrowsE2eHarness.arrowDescriptions(device).size)

        if (heartHintUnseen) {
            assertNotNull(
                "one-time heart hint should appear on first-ever blocked tap",
                device.wait(
                    Until.findObject(By.textContains(ArrowsE2eHarness.HEART_HINT_PREFIX)),
                    ArrowsE2eHarness.EFFECT_TIMEOUT_MS,
                ),
            )
        }

        // Confirm restart restores hearts and clears the heart hint so it never shows a second time.
        confirmRestartDialog(device)
        assertTrue(
            "restart did not restore 3 hearts",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.heartsDescription(device) == "3 hearts left"
            },
        )
        assertNull(
            "heart hint should clear after restart",
            device.wait(
                Until.findObject(By.textContains(ArrowsE2eHarness.HEART_HINT_PREFIX)),
                ArrowsE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        // Second blocked tap spends a heart again without re-showing the one-time explanation.
        ArrowsE2eHarness.tapBlockedArrowAndWaitHeartLoss(device, blocked, puzzle.cols, "2 hearts left")
        assertNull(
            "heart hint must not reappear after already being seen",
            device.wait(
                Until.findObject(By.textContains(ArrowsE2eHarness.HEART_HINT_PREFIX)),
                ArrowsE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tapThenRestart_cancelKeepsProgress_confirmRestoresArrowsAndHearts() {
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
        val arrowsBefore = ArrowsE2eHarness.arrowDescriptions(device)
        val clearable = ArrowsRules.clearableNow(ArrowsE2eHarness.freshState(puzzle)).first()
        val clearedDesc = ArrowsE2eHarness.arrowDescription(clearable, puzzle.cols)

        ArrowsE2eHarness.tapArrowAndWaitCleared(device, clearable, puzzle.cols)

        // Open Restart confirmation dialog and press Cancel: progress must stay intact.
        openRestartDialog(device)
        assertNotNull(
            "restart confirmation body missing",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_MESSAGE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        requireNotNull(
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.CANCEL_BUTTON)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        ) { "Cancel button missing in restart dialog" }.click()

        assertTrue(
            "restart dialog did not dismiss on Cancel",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)) == null
            },
        )
        assertNull("cancelled restart must not restore cleared arrow", device.findObject(By.desc(clearedDesc)))

        // Open Restart confirmation dialog again and confirm Restart: board must fully restore.
        confirmRestartDialog(device)
        val restored =
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device) == arrowsBefore &&
                    ArrowsE2eHarness.heartsDescription(device) == "3 hearts left" &&
                    device.findObject(By.text(ArrowsE2eHarness.HOW_TO_PLAY)) != null
            }
        assertTrue("confirming Restart did not restore board state and how-to-play prompt", restored)
        assertEquals(packageName, device.currentPackageName)
    }

    private fun openRestartDialog(device: UiDevice) {
        ArrowsE2eHarness.dismissAchievementBanners(device)
        requireNotNull(
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_BUTTON)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        ) { "Restart button never appeared" }.click()
        assertNotNull(
            "Restart confirmation dialog did not open",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
    }

    private fun confirmRestartDialog(device: UiDevice) {
        openRestartDialog(device)
        val confirm =
            requireNotNull(device.findObjects(By.text(ArrowsE2eHarness.RESTART_BUTTON)).lastOrNull()) {
                "Restart confirm button missing from dialog"
            }
        confirm.click()
        assertTrue(
            "restart dialog did not dismiss on Confirm",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                device.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)) == null
            },
        )
    }
}
