package com.vayunmathur.web.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings screen E2E coverage:
 * - Search Engine picker dialog (verifying MA Search is selectable and updates
 *   the omnibox placeholder).
 * - Cache Mode picker dialog.
 * - Toggle settings (Desktop mode, Block third-party cookies, JavaScript,
 *   Toolbar at bottom moving chrome to top and back to bottom).
 * - Clear Browsing Data dialog (Cancel preserves data; Confirm wipes History
 *   and Site Data).
 */
@RunWith(AndroidJUnit4::class)
class SettingsE2eTest {
    private val harness = WebE2eHarness()
    private var server: TestLoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
    }

    @Test
    fun settings_searchEngineMaSearchAndCacheModeDialogs() {
        harness.launchBrowser()

        harness.openMenuAndTapText(SETTINGS_TEXT)
        harness.clickTextContains(SEARCH_ENGINE_TEXT)

        val maSearchOption = harness.scrollDialogToAndFind(By.textContains(MA_SEARCH_TEXT))
        assertNotNull("MA Search was not selectable in Search Engine dialog", maSearchOption)
        harness.clickCenter(maSearchOption!!)

        assertNotNull(
            "Settings did not update Search engine label to MA Search",
            harness.device.wait(Until.findObject(By.textContains(MA_SEARCH_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Pick Cache Mode -> Cache first.
        harness.clickTextContains(CACHE_MODE_TEXT)
        val cacheFirstOption = harness.scrollDialogToAndFind(By.textContains(CACHE_FIRST_TEXT))
        assertNotNull("Cache first option missing in Cache Mode dialog", cacheFirstOption)
        harness.clickCenter(cacheFirstOption!!)
        assertNotNull(
            "Settings did not update Cache mode label to Cache first",
            harness.device.wait(Until.findObject(By.textContains(CACHE_FIRST_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Return to browser and verify omnibox hint reflects MA Search.
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()
        assertNotNull(
            "omnibox hint never updated to MA Search",
            harness.device.wait(Until.findObject(By.text(MA_SEARCH_HINT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_togglesAndToolbarPosition() {
        harness.launchBrowser()

        // Default toolbar position is bottom half of display.
        val initialBar =
            harness.device.wait(
                Until.findObject(By.descStartsWith(WebE2eHarness.ADDRESS_BAR_DESC_PREFIX).enabled(true)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("address bar missing on launch", initialBar)
        assertTrue(
            "expected toolbar at bottom by default",
            initialBar!!.visibleBounds.centerY() > harness.device.displayHeight / 2,
        )

        harness.openMenuAndTapText(SETTINGS_TEXT)

        // Toggle JavaScript (and restore it), Block third-party cookies, and Desktop mode.
        harness.toggleSwitchAndVerify(JAVASCRIPT_TEXT)
        harness.toggleSwitchAndVerify(JAVASCRIPT_TEXT)
        harness.toggleSwitchAndVerify(BLOCK_THIRD_PARTY_TEXT)
        harness.toggleSwitchAndVerify(DESKTOP_MODE_TEXT)

        // Toggle Toolbar at bottom OFF -> toolbar moves to top and stays fully interactive.
        val atBottomAfterOff = harness.toggleSwitchAndVerify(TOOLBAR_AT_BOTTOM_TEXT)
        assertTrue("Toolbar at bottom should now be false", !atBottomAfterOff)
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        val topBar =
            harness.device.wait(
                Until.findObject(By.descStartsWith(WebE2eHarness.ADDRESS_BAR_DESC_PREFIX).enabled(true)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("address bar missing after moving toolbar to top", topBar)
        assertTrue(
            "address bar did not move to top half of screen",
            topBar!!.visibleBounds.centerY() < harness.device.displayHeight / 2,
        )

        // Re-open Settings from top toolbar and move toolbar back to bottom.
        harness.openMenuAndTapText(SETTINGS_TEXT)
        val atBottomAfterOn = harness.toggleSwitchAndVerify(TOOLBAR_AT_BOTTOM_TEXT)
        assertTrue("Toolbar at bottom should be restored to true", atBottomAfterOn)
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        val bottomBar =
            harness.device.wait(
                Until.findObject(By.descStartsWith(WebE2eHarness.ADDRESS_BAR_DESC_PREFIX).enabled(true)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("address bar missing after moving toolbar back to bottom", bottomBar)
        assertTrue(
            "address bar did not move back to bottom half of screen",
            bottomBar!!.visibleBounds.centerY() > harness.device.displayHeight / 2,
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_clearBrowsingDataDialog_cancelAndConfirm() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        // Populate History and Site Data with a real loopback visit.
        harness.navigateTo(srv.url("/one"))
        assertNotNull(harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT))

        harness.openMenuAndTapText(SETTINGS_TEXT)
        val clearRow = harness.scrollToAndFind(By.textContains(CLEAR_BROWSING_DATA_TEXT))
        assertNotNull("Clear browsing data row missing in Settings", clearRow)
        harness.clickCenter(clearRow!!)

        // Dialog Cancel preserves browsing data.
        assertNotNull(
            "Clear browsing data dialog never opened",
            harness.device.wait(
                Until.findObject(By.text(CLEAR_BROWSING_DATA_DIALOG_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickText(CANCEL_TEXT)
        val historyRowAfterCancel = harness.scrollToAndFind(By.textContains(HISTORY_TEXT))
        assertNotNull("History row missing in Settings", historyRowAfterCancel)
        harness.clickCenter(historyRowAfterCancel!!)
        assertNotNull(
            "History entry disappeared after cancelling Clear browsing data",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.device.pressBack()
        assertNotNull(
            "Settings screen did not return after History",
            harness.device.wait(Until.findObject(By.text(SETTINGS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Dialog Confirm wipes History and Site Data.
        harness.scrollToAndClick(
            By.textContains(CLEAR_BROWSING_DATA_TEXT),
            "Clear browsing data row missing on second pass",
        )
        harness.clickText(CLEAR_TEXT)
        assertTrue(
            "Clear browsing data dialog did not dismiss",
            harness.device.wait(
                Until.gone(By.text(CLEAR_BROWSING_DATA_DIALOG_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        harness.scrollToAndClick(
            By.textContains(HISTORY_TEXT),
            "History row missing after Clear",
        )
        assertNotNull(
            "History not empty after Clear browsing data",
            harness.device.wait(Until.findObject(By.text(NO_HISTORY_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        assertTrue(
            "History screen did not dismiss after back",
            harness.device.wait(Until.gone(By.text(NO_HISTORY_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Settings screen did not return after cleared History",
            harness.device.wait(Until.findObject(By.text(SETTINGS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        harness.scrollToAndClick(
            By.textContains(SITE_DATA_TEXT),
            "Site data row missing after Clear",
        )
        assertNotNull(
            "Site data not empty after Clear browsing data",
            harness.device.wait(Until.findObject(By.text(NO_SITE_DATA_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val SETTINGS_TEXT = "Settings"
        private const val SEARCH_ENGINE_TEXT = "Search engine"
        private const val MA_SEARCH_TEXT = "MA Search"
        private const val MA_SEARCH_HINT = "Search with MA Search or enter address"
        private const val CACHE_MODE_TEXT = "Cache mode"
        private const val CACHE_FIRST_TEXT = "Cache first"
        private const val DESKTOP_MODE_TEXT = "Desktop mode"
        private const val BLOCK_THIRD_PARTY_TEXT = "Block third-party cookies"
        private const val JAVASCRIPT_TEXT = "JavaScript"
        private const val TOOLBAR_AT_BOTTOM_TEXT = "Toolbar at bottom"
        private const val CLEAR_BROWSING_DATA_TEXT = "Clear browsing data"
        private const val CLEAR_BROWSING_DATA_DIALOG_TITLE = "Clear browsing data?"
        private const val HISTORY_TEXT = "History"
        private const val NO_HISTORY_TEXT = "No history yet"
        private const val SITE_DATA_TEXT = "Site data"
        private const val NO_SITE_DATA_TEXT = "No site data"
        private const val CANCEL_TEXT = "Cancel"
        private const val CLEAR_TEXT = "Clear"
    }
}
