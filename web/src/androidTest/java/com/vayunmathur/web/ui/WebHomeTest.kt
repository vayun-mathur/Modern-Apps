package com.vayunmathur.web.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: launch onto the browser, open the omnibox editor via the address bar,
 * type a query, verify it stays put, clear it, and close the editor cleanly.
 */
@RunWith(AndroidJUnit4::class)
class WebHomeTest {
    private val harness = WebE2eHarness()

    @Test
    fun addressBar_typeQuery_queryStaysVisible() {
        harness.launchBrowser()

        val omnibox = harness.openOmniboxEditor()
        omnibox.click()
        omnibox.setText(QUERY)
        assertNotNull(
            "typed query never appeared in the omnibox editor",
            harness.device.wait(Until.findObject(By.text(QUERY)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Clear address button clears the draft cleanly.
        harness.clickDescContains(WebE2eHarness.CLEAR_ADDRESS_DESC)
        assertTrue(
            "typed query did not clear after tapping Clear address",
            harness.device.wait(Until.gone(By.text(QUERY)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Close address bar button returns to live browser chrome.
        harness.clickDescContains(WebE2eHarness.CLOSE_ADDRESS_BAR_DESC)
        harness.waitForBrowserChromeReady()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val QUERY = "hello"
    }
}
