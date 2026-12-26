package com.vayunmathur.launcher.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.launcher.platform.KEY_DRAWER_LIST_LAYOUT
import com.vayunmathur.launcher.platform.KEY_DRAWER_TWO_LINE
import com.vayunmathur.launcher.platform.KEY_LAUNCH_COUNTS
import com.vayunmathur.launcher.platform.serializeLaunchCounts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for the app drawer (`DrawerContent` / `DrawerCells` / `DrawerFastScroll`):
 * - Opening via swipe-up and workspace options ("Apps list"); closing via swipe-down and Back.
 * - Searching: prefix matching, case-insensitivity, no-match empty state, and clearing search.
 * - Vertical scrolling and right-edge fast scroll strip scrubbing.
 * - Predictions row populated from DataStore launch counts (and hidden while searching).
 * - List layout & two-line label settings reflected live in the drawer.
 * - Long-press behavior in drawer (does not open workspace `ItemMenuContent`).
 */
@RunWith(AndroidJUnit4::class)
class AppDrawerE2eTest {
    private lateinit var installedApps: List<InstalledLaunchableApp>
    private lateinit var targetApp: InstalledLaunchableApp

    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = true)
        installedApps = LauncherE2eHarness.discoverInstalledApps()
        targetApp = LauncherE2eHarness.pickSystemApp(installedApps)
        runBlocking {
            LauncherE2eHarness.repo().upsert(
                targetApp.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = "Home Anchor"),
            )
        }
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = false)
    }

    @Test
    fun drawerOpenCloseBySwipeBackAndOptions() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")

        // Swipe up opens drawer.
        assertTrue("swipe up did not open drawer", LauncherE2eHarness.openDrawerBySwipe(device))
        assertNotNull(LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER))

        // Swipe down from top of drawer closes it.
        assertTrue("swipe down did not close drawer", LauncherE2eHarness.closeDrawerBySwipeDown(device))
        assertNotNull("home anchor missing after swipe-down close", LauncherE2eHarness.waitText(device, "Home Anchor"))

        // Re-open via swipe up and close via Back.
        assertTrue(LauncherE2eHarness.openDrawerBySwipe(device))
        device.pressBack()
        assertTrue(
            "Back did not close drawer",
            LauncherE2eHarness.waitTextGone(device, LauncherE2eHarness.SEARCH_PLACEHOLDER),
        )
        assertNotNull(LauncherE2eHarness.waitText(device, "Home Anchor"))

        // Open via Workspace options -> Apps list.
        assertTrue(LauncherE2eHarness.openWorkspaceOptions(device))
        LauncherE2eHarness.waitText(device, "Apps list")!!.click()
        assertNotNull(
            "Apps list did not open drawer",
            LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER),
        )
        device.pressBack()
        assertTrue(LauncherE2eHarness.waitTextGone(device, LauncherE2eHarness.SEARCH_PLACEHOLDER))
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun drawerSearchCaseInsensitiveClearAndNoMatchEmptyState() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openDrawerBySwipe(device))

        // Pick an app whose label has at least 4 characters so a 3-char prefix cannot match the
        // full label node by accident on the EditText itself.
        val searchable = installedApps.firstOrNull { it.label.length >= 4 } ?: targetApp
        val lowerPrefix = searchable.label.take(3).lowercase()
        val upperPrefix = searchable.label.take(3).uppercase()

        // Lowercase search matches.
        assertTrue(LauncherE2eHarness.setSearchQuery(device, lowerPrefix))
        assertNotNull(
            "lowercase query '$lowerPrefix' did not match '${searchable.label}'",
            LauncherE2eHarness.waitText(device, searchable.label),
        )

        // Uppercase search matches (case-insensitive).
        assertTrue(LauncherE2eHarness.setSearchQuery(device, upperPrefix))
        assertNotNull(
            "uppercase query '$upperPrefix' did not match '${searchable.label}'",
            LauncherE2eHarness.waitText(device, searchable.label),
        )

        // Non-matching query displays exact empty state and hides the matched app.
        val missingQuery = "qqq-no-app-999"
        assertTrue(LauncherE2eHarness.setSearchQuery(device, missingQuery))
        assertNotNull(
            "no-match empty state text missing",
            LauncherE2eHarness.waitText(device, "No apps match \"$missingQuery\""),
        )
        assertNull(
            "matched app should not remain visible on non-matching query",
            LauncherE2eHarness.waitText(device, searchable.label, LauncherE2eHarness.QUICK_TIMEOUT_MS),
        )

        // Clear search using the clear IconButton inside StockSearchPill (or emptying EditText).
        val clearButton =
            device.findObject(By.clickable(true).descContains("Close"))
                ?: device.findObject(By.clickable(true).descContains("Clear"))
        if (clearButton != null) {
            clearButton.click()
            SystemClock.sleep(400L)
        } else {
            assertTrue(LauncherE2eHarness.setSearchQuery(device, ""))
        }
        assertNotNull(
            "Search placeholder did not reappear after clearing query",
            LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER),
        )
        assertTrue(
            "empty-state text should disappear after clearing search",
            LauncherE2eHarness.waitTextGone(device, "No apps match \"$missingQuery\""),
        )
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun drawerScrollAndFastScrollStrip() {
        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openDrawerBySwipe(device))

        val width = device.displayWidth
        val height = device.displayHeight

        // Scroll drawer list down and gently back up (without flinging the drawer closed).
        device.swipe(width / 2, (height * 0.75).toInt(), width / 2, (height * 0.25).toInt(), 20)
        SystemClock.sleep(400L)
        device.swipe(width / 2, (height * 0.42).toInt(), width / 2, (height * 0.58).toInt(), 35)
        SystemClock.sleep(400L)

        // Scrub down the right-edge fast scroll strip (inside the 58dp touch strip, clear of the
        // 24dp Android edge-back gesture zone).
        val stripX = width - 80
        device.swipe(stripX, (height * 0.25).toInt(), stripX, (height * 0.75).toInt(), 30)
        SystemClock.sleep(400L)
        device.swipe(stripX, (height * 0.75).toInt(), stripX, (height * 0.25).toInt(), 30)
        SystemClock.sleep(400L)

        // Drawer remains interactive and responsive after scrolling + fast-scroll scrubbing.
        assertNotNull(LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER))
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun drawerPredictionsRowVisibleWhenSeededAndHiddenDuringSearch() {
        // Pick the last alphabetically installed app so without predictions it sits at the bottom
        // of the A-Z drawer, while with a high launch count it surfaces in the top PredictionsRow.
        val predicted = installedApps.last()
        val firstAlpha = installedApps.first()
        runBlocking {
            val serialized = serializeLaunchCounts(mapOf(predicted.key to 42L))
            LauncherE2eHarness.dataStore().setString(KEY_LAUNCH_COUNTS, serialized)
        }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openDrawerBySwipe(device))

        // PredictionsRow shows the most-launched app immediately at the top without scrolling.
        assertNotNull(
            "predicted app '${predicted.label}' should appear in PredictionsRow at top of drawer",
            LauncherE2eHarness.waitText(device, predicted.label),
        )

        // Searching for a different app hides the predictions row and filters the list.
        if (!firstAlpha.label.equals(predicted.label, ignoreCase = true)) {
            val query = firstAlpha.label.take(3)
            assertTrue(LauncherE2eHarness.setSearchQuery(device, query))
            assertNotNull(LauncherE2eHarness.waitText(device, firstAlpha.label))
            if (!predicted.label.contains(query, ignoreCase = true)) {
                assertNull(
                    "predictions row must hide while searching for '$query'",
                    LauncherE2eHarness.waitText(device, predicted.label, LauncherE2eHarness.QUICK_TIMEOUT_MS),
                )
            }
        }
    }

    @Test
    fun drawerListLayoutAndTwoLineLabelsSettingsReflectInDrawer() {
        runBlocking {
            val ds = LauncherE2eHarness.dataStore()
            ds.setBoolean(KEY_DRAWER_LIST_LAYOUT, true)
            ds.setBoolean(KEY_DRAWER_TWO_LINE, true)
        }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = "Home Anchor")
        assertTrue(LauncherE2eHarness.openDrawerBySwipe(device))

        // In 1-column list layout, search and app labels remain visible and filter cleanly.
        val firstAlpha = installedApps.first()
        assertNotNull(
            "first app '${firstAlpha.label}' missing in drawer list layout",
            LauncherE2eHarness.waitText(device, firstAlpha.label),
        )
        val prefix = targetApp.label.take(3)
        assertTrue(LauncherE2eHarness.setSearchQuery(device, prefix))
        assertNotNull(LauncherE2eHarness.waitText(device, targetApp.label))

        // Clear search and verify long-press in drawer does not open workspace ItemMenuContent.
        assertTrue(LauncherE2eHarness.setSearchQuery(device, ""))
        val tile = LauncherE2eHarness.waitText(device, firstAlpha.label)
        assertNotNull(tile)
        LauncherE2eHarness.longPressObject(device, tile!!)
        assertFalse(
            "drawer long-press has itemId=null and must not open workspace ItemMenuContent",
            device.hasObject(By.text("App info")),
        )
        assertEquals(LauncherE2eHarness.pkg(), device.currentPackageName)
    }
}
