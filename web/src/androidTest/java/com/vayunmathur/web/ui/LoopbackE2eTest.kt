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
 * Loopback e2e: no real internet. A raw `ServerSocket` HTTP server serves
 * deterministic pages on `127.0.0.1`; verifies page load, same-origin
 * cross-path navigation, in-page link click, system & menu Back, menu Forward,
 * menu Reload (with fresh HTTP request), and bookmarking the loaded page.
 */
@RunWith(AndroidJUnit4::class)
class LoopbackE2eTest {
    private val harness = WebE2eHarness()
    private var server: TestLoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
    }

    @Test
    fun loopbackPage_renderNavigateBackForwardReload_bookmarkAppears() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        // Load loopback page one and assert its content rendered.
        harness.navigateTo(srv.url("/one"))
        assertNotNull(
            "loopback page one text never rendered",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )

        // Navigate to page two via omnibox (cross-path same-origin navigation).
        harness.navigateTo(srv.url("/two"))
        assertNotNull(
            "loopback page two text never rendered",
            harness.waitForWebText(WebE2eHarness.PAGE_TWO_TEXT),
        )

        // Navigate to page three by clicking the in-page HTML link.
        val linkToThree = harness.waitForWebText(WebE2eHarness.PAGE_TWO_LINK_TEXT)
        assertNotNull("in-page link to page three never appeared", linkToThree)
        harness.clickCenter(linkToThree!!)
        assertNotNull(
            "loopback page three text never rendered after clicking link",
            harness.waitForWebText(WebE2eHarness.PAGE_THREE_TEXT),
        )

        // System Back returns from page three to page two.
        harness.device.pressBack()
        assertNotNull(
            "system back did not return to loopback page two",
            harness.waitForWebText(WebE2eHarness.PAGE_TWO_TEXT),
        )

        // Menu Back icon returns from page two to page one.
        harness.openMenuAndTapIcon(WebE2eHarness.BACK_DESC)
        assertNotNull(
            "menu back did not return to loopback page one",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )

        // Menu Forward icon returns from page one to page two.
        harness.openMenuAndTapIcon(WebE2eHarness.FORWARD_DESC)
        assertNotNull(
            "menu forward did not return to loopback page two",
            harness.waitForWebText(WebE2eHarness.PAGE_TWO_TEXT),
        )

        // Menu Refresh icon reloads page two cleanly (issuing a fresh request).
        val hitsBeforeReload = srv.hitsFor("/two")
        harness.openMenuAndTapIcon(WebE2eHarness.REFRESH_DESC)
        assertNotNull(
            "loopback page two missing after reload",
            harness.waitForWebText(WebE2eHarness.PAGE_TWO_TEXT),
        )
        assertTrue(
            "reload did not re-request /two (before=$hitsBeforeReload, after=${srv.hitsFor("/two")})",
            srv.hitsFor("/two") > hitsBeforeReload,
        )

        // Bookmark the current page, verify menu flips to Remove bookmark, and verify in Bookmarks.
        harness.openMenuAndTapText(ADD_BOOKMARK_TEXT)
        harness.openMenu()
        assertNotNull(
            "menu did not switch to Remove bookmark after bookmarking",
            harness.device.wait(Until.findObject(By.text(REMOVE_BOOKMARK_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val bookmarksItem =
            harness.device.wait(
                Until.findObject(By.text(BOOKMARKS_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Bookmarks menu item not found", bookmarksItem)
        harness.clickCenter(bookmarksItem!!)
        assertNotNull(
            "bookmarked loopback page never appeared in Bookmarks",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_TWO_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val ADD_BOOKMARK_TEXT = "Add bookmark"
        private const val REMOVE_BOOKMARK_TEXT = "Remove bookmark"
        private const val BOOKMARKS_TEXT = "Bookmarks"
    }
}
