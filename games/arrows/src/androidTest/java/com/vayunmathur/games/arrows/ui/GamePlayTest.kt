package com.vayunmathur.games.arrows.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.arrows.domain.ArrowsRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gameplay journey: launch onto Level 1, tap Restart on a fresh board (restarts directly with no
 * confirmation dialog), tap a clearable arrow, and verify the arrow clears while the board stays
 * in front.
 */
@RunWith(AndroidJUnit4::class)
class GamePlayTest {
    @Test
    fun launch_restart_tapArrow_staysOnBoard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        // Fresh board: Restart applies directly without showing a confirmation dialog.
        val restart =
            requireNotNull(
                device.wait(
                    Until.findObject(By.text(ArrowsE2eHarness.RESTART_BUTTON)),
                    ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
                ),
            ) { "restart button never appeared on the arrows board" }
        restart.click()
        assertNull(
            "restart confirmation should not appear on a fresh board",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_CONFIRM_TITLE)),
                ArrowsE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "arrows board vanished after fresh restart",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Deterministically tap a clearable arrow on Level 1 and verify it flies off.
        val puzzle = ArrowsE2eHarness.casualPuzzleFor(1)
        val clearable = ArrowsRules.clearableNow(ArrowsE2eHarness.freshState(puzzle)).first()
        ArrowsE2eHarness.tapArrowAndWaitCleared(device, clearable, puzzle.cols)

        assertNotNull(
            "arrows board vanished after tapping an arrow",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
