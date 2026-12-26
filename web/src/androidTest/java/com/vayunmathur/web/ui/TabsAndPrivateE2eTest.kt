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
 * Tab Switcher and Private-tab isolation E2E coverage:
 * creating tabs, switching between tabs, closing tabs, closing the last tab
 * (replaced with 1 fresh tab instead of 0 tabs), clearing all tabs, and
 * private-tab isolation (no History or Site Data leaks).
 */
@RunWith(AndroidJUnit4::class)
class TabsAndPrivateE2eTest {
    private val harness = WebE2eHarness()
    private var server: TestLoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
    }

    @Test
    fun tabSwitcher_createSwitchCloseAndCloseLastTab_replacesWithFreshTab() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        // Tab 1 loads /one.
        harness.navigateTo(srv.url("/one"))
        assertNotNull(
            "loopback page one never rendered in tab 1",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )

        // Open Tab Switcher and create a second tab via the top-bar Add action.
        harness.openTabSwitcher()
        assertNotNull(
            "tab switcher did not show 1 tab",
            harness.device.wait(Until.findObject(By.text(ONE_TAB_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "tab 1 tile never appeared",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickDesc(WebE2eHarness.ADD_DESC)
        assertNotNull(
            "tab count did not increment to 2 tabs",
            harness.device.wait(Until.findObject(By.text(TWO_TABS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Dismiss switcher (the new tab is already active) and navigate tab 2 to /two.
        harness.clickDesc(WebE2eHarness.CLOSE_DESC)
        harness.waitForBrowserChromeReady()
        harness.navigateTo(srv.url("/two"))
        assertNotNull(
            "loopback page two never rendered in tab 2",
            harness.waitForWebText(WebE2eHarness.PAGE_TWO_TEXT),
        )

        // Open Tab Switcher and switch back to tab 1.
        harness.openTabSwitcher()
        assertNotNull(
            "tab 2 tile never appeared",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_TWO_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickTextContains(WebE2eHarness.PAGE_ONE_TITLE)
        assertNotNull(
            "switching back to tab 1 did not display page one",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )

        // Close tab 2; 1 tab remains.
        harness.openTabSwitcher()
        harness.clickDescContains(WebE2eHarness.CLOSE_TAB_PREFIX + WebE2eHarness.PAGE_TWO_TITLE)
        assertNotNull(
            "closing tab 2 did not reduce count to 1 tab",
            harness.device.wait(Until.findObject(By.text(ONE_TAB_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Close the LAST tab: browser must replace it with 1 fresh New tab, never 0 tabs.
        harness.clickDescContains(WebE2eHarness.CLOSE_TAB_PREFIX + WebE2eHarness.PAGE_ONE_TITLE)
        assertTrue(
            "closed last tab tile did not disappear",
            harness.device.wait(
                Until.gone(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "closing the last tab did not leave 1 fresh tab",
            harness.device.wait(Until.findObject(By.text(ONE_TAB_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "replacement fresh New tab tile did not appear",
            harness.device.wait(
                Until.findObject(By.descContains(WebE2eHarness.CLOSE_TAB_PREFIX + NEW_TAB_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickDesc(WebE2eHarness.CLOSE_DESC)
        harness.waitForBrowserChromeReady()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun tabSwitcher_clearAllTabs_replacesWithOneFreshTab() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        harness.navigateTo(srv.url("/one"))
        assertNotNull(harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT))
        harness.openMenuAndTapText(NEW_TAB_TEXT)
        harness.waitForBrowserChromeReady()
        harness.navigateTo(srv.url("/two"))
        assertNotNull(harness.waitForWebText(WebE2eHarness.PAGE_TWO_TEXT))

        harness.openTabSwitcher()
        assertNotNull(
            "expected 2 tabs before Clear all tabs",
            harness.device.wait(Until.findObject(By.text(TWO_TABS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val clearAll = harness.scrollToAndFind(By.text(CLEAR_ALL_TABS_TEXT))
        assertNotNull("Clear all tabs button never appeared", clearAll)
        harness.clickCenter(clearAll!!)

        assertNotNull(
            "Clear all tabs did not replace with 1 fresh tab",
            harness.device.wait(Until.findObject(By.text(ONE_TAB_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "fresh New tab tile missing after Clear all tabs",
            harness.device.wait(
                Until.findObject(By.descContains(WebE2eHarness.CLOSE_TAB_PREFIX + NEW_TAB_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun privateTab_browsingDoesNotLeakToHistoryOrSiteData() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        // Open a private tab from the overflow menu.
        harness.openMenuAndTapText(NEW_PRIVATE_TAB_TEXT)
        harness.waitForBrowserChromeReady()

        // Verify Tab Switcher marks the private tab with the Private prefix.
        harness.openTabSwitcher()
        assertNotNull(
            "private tab prefix never appeared in Tab Switcher",
            harness.device.wait(
                Until.findObject(By.textContains(PRIVATE_PREFIX)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickDesc(WebE2eHarness.CLOSE_DESC)
        harness.waitForBrowserChromeReady()

        // Browse to a loopback page inside the private tab.
        harness.navigateTo(srv.url("/private"))
        assertNotNull(
            "private loopback page never rendered",
            harness.waitForWebText(WebE2eHarness.PRIVATE_PAGE_TEXT),
        )

        // Private visits must NOT appear in History.
        harness.openMenuAndTapIcon(WebE2eHarness.HISTORY_DESC)
        assertNotNull(
            "History should remain empty after private-tab browsing",
            harness.device.wait(Until.findObject(By.text(NO_HISTORY_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        // Private visits must NOT appear in Site data.
        harness.openMenuAndTapText(SITE_DATA_TEXT)
        assertNotNull(
            "Site data should remain empty after private-tab browsing",
            harness.device.wait(Until.findObject(By.text(NO_SITE_DATA_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val ONE_TAB_TEXT = "1 tab"
        private const val TWO_TABS_TEXT = "2 tabs"
        private const val NEW_TAB_TEXT = "New tab"
        private const val NEW_PRIVATE_TAB_TEXT = "New private tab"
        private const val CLEAR_ALL_TABS_TEXT = "Clear all tabs"
        private const val PRIVATE_PREFIX = "Private"
        private const val NO_HISTORY_TEXT = "No history yet"
        private const val SITE_DATA_TEXT = "Site data"
        private const val NO_SITE_DATA_TEXT = "No site data"
    }
}
