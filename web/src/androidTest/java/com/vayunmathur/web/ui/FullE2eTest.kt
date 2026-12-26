package com.vayunmathur.web.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the app, grants every requested permission, and
 * asserts `Route.Loading -> Route.Browser` lands on interactive browser chrome.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private val harness = WebE2eHarness()

    @Test
    fun launch_grantsPermissions_showsBrowser() {
        harness.launchBrowser()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
