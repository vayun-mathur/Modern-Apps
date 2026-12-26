package com.vayunmathur.games.arrows.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the app from clean state, grants every requested permission, and
 * asserts it gets past the permission screen onto Level 1 with hearts, how-to-play prompt,
 * Restart control, and rendered arrows.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsBoard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val packageName =
            ArrowsE2eHarness.launchMain(
                device = device,
                targetContext = instrumentation.targetContext,
                uiAutomation = instrumentation.uiAutomation,
                resetState = true,
            )

        assertNotNull(
            "Level 1 title never appeared",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals("3 hearts left", ArrowsE2eHarness.heartsDescription(device))
        assertNotNull(
            "how-to-play prompt missing on fresh board",
            device.wait(Until.findObject(By.text(ArrowsE2eHarness.HOW_TO_PLAY)), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Restart button missing on board",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.RESTART_BUTTON)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        val expectedArrows = ArrowsE2eHarness.casualPuzzleFor(1).pieces.size
        assertTrue(
            "expected $expectedArrows arrows on Level 1, got ${ArrowsE2eHarness.arrowDescriptions(device)}",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device).size == expectedArrows
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
