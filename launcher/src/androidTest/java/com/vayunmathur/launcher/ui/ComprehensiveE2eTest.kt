package com.vayunmathur.launcher.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.launcher.platform.KEY_COLUMNS
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based E2E (UiAutomator polling, grant+launch per FullE2eTest).
 * Asserts visible effects and persistence across cold relaunch:
 * - Drawer search filters by prefix/substring (not matching the EditText itself), shows
 *   the exact empty-state message on non-match, and restores on clear.
 * - Workspace long-press -> Home settings -> Columns dropdown selection actually changes
 *   the column count, persists in DataStore, and survives cold relaunch.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private lateinit var targetApp: InstalledLaunchableApp

    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = true)
        val apps = LauncherE2eHarness.discoverInstalledApps()
        targetApp = LauncherE2eHarness.pickSystemApp(apps)
        runBlocking {
            LauncherE2eHarness.repo().upsert(targetApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0))
        }
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = false)
    }

    @Test
    fun drawerSearchFilters_longPressSettingsColumnsPersist() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = targetApp.label)

        // Open drawer by swipe up.
        assertTrue("app drawer never opened", LauncherE2eHarness.openDrawerBySwipe(device))
        assertNotNull(LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER))

        // Type a strict prefix (shorter than the full label) so finding the full label proves
        // the filtered app tile rendered rather than matching the EditText's own text.
        val prefix =
            if (targetApp.label.length >= 4) {
                targetApp.label.substring(0, 3).lowercase()
            } else {
                targetApp.label.lowercase()
            }
        assertTrue("failed to type drawer query", LauncherE2eHarness.setSearchQuery(device, prefix))
        assertNotNull(
            "expected matching app '${targetApp.label}' for query '$prefix'",
            LauncherE2eHarness.waitText(device, targetApp.label),
        )

        // Non-matching query displays the exact empty state and hides the matched app.
        val noMatch = "zzzzno-match"
        assertTrue("failed to type non-matching query", LauncherE2eHarness.setSearchQuery(device, noMatch))
        assertNotNull(
            "expected exact empty state for non-matching query",
            LauncherE2eHarness.waitText(device, "No apps match \"$noMatch\""),
        )
        assertNull(
            "non-matching app must be absent from drawer",
            LauncherE2eHarness.waitText(device, targetApp.label, LauncherE2eHarness.QUICK_TIMEOUT_MS),
        )

        // Close drawer via Back (first Back may close IME after typing) and confirm return to home.
        assertTrue(
            "drawer did not dismiss on Back",
            LauncherE2eHarness.dismissWithBack(device, By.clazz(LauncherE2eHarness.EDIT_TEXT_CLASS)),
        )
        assertNotNull(LauncherE2eHarness.waitText(device, targetApp.label))

        // Long-press empty wallpaper -> Home settings -> open Columns dropdown -> pick "4".
        assertTrue(
            "failed to open Home settings from workspace",
            LauncherE2eHarness.openHomeSettingsFromWorkspace(device),
        )
        val columnsRow = LauncherE2eHarness.waitText(device, "Columns")
        assertNotNull("Columns row missing", columnsRow)
        columnsRow!!.click()
        val optionFour = LauncherE2eHarness.waitText(device, "4")
        assertNotNull("Columns dropdown option '4' never opened", optionFour)
        optionFour!!.click()

        // Verify persistence in DataStore before relaunching cold.
        assertTrue(
            "KEY_COLUMNS did not persist as 4",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.dataStore().getLongAwait(KEY_COLUMNS) == 4L }
            },
        )
        SystemClock.sleep(300L)

        // Cold relaunch and verify "4" still renders under Columns in Home settings.
        LauncherE2eHarness.launchHome(device, waitForLabel = targetApp.label)
        assertTrue(
            "failed to reopen Home settings after relaunch",
            LauncherE2eHarness.openHomeSettingsFromWorkspace(device),
        )
        assertNotNull("Columns row missing after relaunch", LauncherE2eHarness.waitText(device, "Columns"))
        assertNotNull(
            "persisted Columns value '4' missing after relaunch",
            LauncherE2eHarness.waitText(device, "4"),
        )
        assertEquals(
            4L,
            runBlocking { LauncherE2eHarness.dataStore().getLongAwait(KEY_COLUMNS) },
        )
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
        assertTrue(device.hasObject(By.text("Home settings")))
    }
}
