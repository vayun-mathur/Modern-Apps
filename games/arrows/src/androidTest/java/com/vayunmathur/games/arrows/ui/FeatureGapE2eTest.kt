package com.vayunmathur.games.arrows.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.arrows.data.DAILY_MIRRORS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e: Daily mode switching (with streak and redirector verification) and Settings
 * toggle state verification + persistence across navigation and activity relaunch.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun dailyMode_openDailyBoard_showsDailyTitleStreakArrowsAndRedirectors() {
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

        ArrowsE2eHarness.selectMode(
            device = device,
            currentTitlePrefix = ArrowsE2eHarness.LEVEL_TITLE_PREFIX,
            targetMenuLabel = ArrowsE2eHarness.MODE_DAILY_LABEL,
        )

        assertNotNull(
            "daily title never appeared after switching to Daily",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.MODE_DAILY_LABEL)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "daily streak text never appeared on Daily board",
            device.wait(Until.findObject(By.textContains("day streak")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val expectedDailyArrows = ArrowsE2eHarness.dailyPuzzleFor(targetContext).pieces.size
        assertTrue(
            "expected $expectedDailyArrows arrows and $DAILY_MIRRORS redirectors on Daily board",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.arrowDescriptions(device).size == expectedDailyArrows &&
                    ArrowsE2eHarness.redirectorCount(device) == DAILY_MIRRORS
            },
        )

        // Switch back to Levels and confirm Level 1 returns cleanly.
        ArrowsE2eHarness.selectMode(
            device = device,
            currentTitlePrefix = ArrowsE2eHarness.MODE_DAILY_LABEL,
            targetMenuLabel = ArrowsE2eHarness.MODE_LEVELS_LABEL,
        )
        assertNotNull(
            "Level 1 never returned after switching back from Daily",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_showBlockedRoutesToggle_flipsCheckedStateAndPersists() {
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

        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.SETTINGS_DESC)
        assertNotNull(
            "settings screen never appeared",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.SETTINGS_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "show blocked routes description missing",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.SHOW_ROUTES_DESC)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        val toggleBefore = ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.SHOW_ROUTES_LABEL)
        assertTrue("show blocked routes toggle should default to checked", toggleBefore.isChecked)

        // Flip OFF and verify checked state updates.
        toggleBefore.click()
        assertTrue(
            "show blocked routes toggle did not flip to unchecked",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                !ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.SHOW_ROUTES_LABEL).isChecked
            },
        )

        // Navigate back to board and reopen Settings: OFF state must persist.
        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.BACK_DESC)
        assertNotNull(
            "did not return to board from Settings",
            device.wait(Until.findObject(By.text("Level 1")), ArrowsE2eHarness.CONTENT_TIMEOUT_MS),
        )
        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.SETTINGS_DESC)
        assertNotNull(
            "settings screen never reopened",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.SETTINGS_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertFalse(
            "unchecked show blocked routes setting did not persist across navigation",
            ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.SHOW_ROUTES_LABEL).isChecked,
        )

        // Relaunch activity without resetting state and verify OFF still persists, then restore ON.
        ArrowsE2eHarness.launchMain(
            device = device,
            targetContext = targetContext,
            uiAutomation = instrumentation.uiAutomation,
            resetState = false,
        )
        ArrowsE2eHarness.clickTopBarAction(device, ArrowsE2eHarness.SETTINGS_DESC)
        assertNotNull(
            "settings screen never appeared after relaunch",
            device.wait(
                Until.findObject(By.text(ArrowsE2eHarness.SETTINGS_TITLE)),
                ArrowsE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        val afterRelaunch = ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.SHOW_ROUTES_LABEL)
        assertFalse("unchecked show blocked routes setting did not persist across relaunch", afterRelaunch.isChecked)

        afterRelaunch.click()
        assertTrue(
            "show blocked routes toggle did not flip back to checked",
            ArrowsE2eHarness.waitUntil(ArrowsE2eHarness.EFFECT_TIMEOUT_MS) {
                ArrowsE2eHarness.findSwitchRow(device, ArrowsE2eHarness.SHOW_ROUTES_LABEL).isChecked
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
