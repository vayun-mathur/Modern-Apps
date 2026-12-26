package com.vayunmathur.uniflix.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ADDONS_DESC
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.APP_NAME
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.HISTORY_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.HOME_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.LISTS_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIES_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.SEARCH_DESC
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.SERIES_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clearTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.launchApp
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.packageName
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.resetState
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitDesc
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full launch smoke E2E: launches Uniflix cleanly offline, grants every
 * requested permission, and verifies startup resolves past `Route.Loading`
 * onto `Route.Home` with the top-bar actions and all five bottom-bar tabs.
 *
 * Navigation starts on `Route.Loading` (`UniflixLoadingScreen`) and resolves
 * in place to `Route.Home` once `HomeViewModel.hasLoaded` flips true after
 * local Room and disk-cache state settle; Home, Movies, Series, Lists, and
 * History live in the shared `BottomNavBar`.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        resetState()
    }

    @After
    fun tearDown() {
        clearTransport()
    }

    @Test
    fun launch_grantsPermissions_showsCatalogHome() {
        val device = launchApp()

        // Home chrome: app title, top-bar Search and Stream addons actions.
        waitText(device, APP_NAME)
        waitDesc(device, SEARCH_DESC)
        waitDesc(device, ADDONS_DESC)

        // All five sibling bottom navigation bar tabs are rendered.
        waitText(device, HOME_TAB)
        waitText(device, MOVIES_TAB)
        waitText(device, SERIES_TAB)
        waitText(device, LISTS_TAB)
        waitText(device, HISTORY_TAB)

        // Process stayed alive in the foreground after settling.
        assertEquals(packageName(), device.currentPackageName)
    }
}
