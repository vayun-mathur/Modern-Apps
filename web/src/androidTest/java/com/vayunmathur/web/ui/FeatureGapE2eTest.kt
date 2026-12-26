package com.vayunmathur.web.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Feature-gap e2e for Web: History after a loopback visit, honest Downloads /
 * Site data / Installed apps empty states, bookmark-folder creation, the
 * global Shields switch, and picking a search engine in Settings.
 *
 * Each test resets app state via [WebE2eHarness.launchBrowser] so earlier
 * tests (such as visiting a loopback page or changing the persisted search
 * engine) never leak into later assertions.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FeatureGapE2eTest {
    private val harness = WebE2eHarness()
    private var server: TestLoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
    }

    @Test
    fun a_loopbackVisit_historyShowsVisitedPage() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        harness.navigateTo(srv.url("/one"))
        assertNotNull(
            "loopback page one text never rendered",
            harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT),
        )

        harness.openMenuAndTapIcon(WebE2eHarness.HISTORY_DESC)
        assertNotNull(
            "History screen never opened",
            harness.device.wait(Until.findObject(By.text(HISTORY_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "visited loopback title never appeared in History",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "visited loopback URL never appeared in History",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.LOOPBACK_HOST)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun b_downloads_showsHonestEmptyState() {
        harness.launchBrowser()

        harness.openMenuAndTapText(DOWNLOADS_TEXT)
        assertNotNull(
            "Downloads screen never opened",
            harness.device.wait(Until.findObject(By.text(DOWNLOADS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "honest no-downloads state never appeared",
            harness.device.wait(Until.findObject(By.text(NO_DOWNLOADS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun c_bookmarks_createFolder_folderAppears() {
        harness.launchBrowser()

        harness.openMenuAndTapText(BOOKMARKS_TEXT)
        assertNotNull(
            "Bookmarks screen never opened",
            harness.device.wait(Until.findObject(By.text(BOOKMARKS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        harness.clickDesc(WebE2eHarness.FOLDER_DESC)
        assertNotNull(
            "new-folder dialog never opened",
            harness.device.wait(Until.findObject(By.text(NEW_FOLDER_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val field =
            harness.device.wait(
                Until.findObject(By.clazz(WebE2eHarness.EDIT_TEXT_CLASS)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("folder-name field never appeared", field)
        field!!.click()
        field.setText(FOLDER_NAME)
        assertNotNull(
            "folder name text did not settle in dialog field",
            harness.device.wait(Until.findObject(By.text(FOLDER_NAME)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.clickEnabledText(CREATE_TEXT)

        assertNotNull(
            "created folder never appeared in Bookmarks",
            harness.device.wait(Until.findObject(By.text(FOLDER_NAME)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun d_siteDataAndInstalledSites_showHonestEmptyStates() {
        harness.launchBrowser()

        harness.openMenuAndTapText(SITE_DATA_TEXT)
        assertNotNull(
            "honest no-site-data state never appeared",
            harness.device.wait(Until.findObject(By.text(NO_SITE_DATA_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        harness.openMenuAndTapText(INSTALLED_APPS_TEXT)
        assertNotNull(
            "honest no-installed-apps state never appeared",
            harness.device.wait(
                Until.findObject(By.text(NO_INSTALLED_APPS_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "installed-apps empty hint never appeared",
            harness.device.wait(
                Until.findObject(By.text(NO_INSTALLED_APPS_HINT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun e_shieldsFromSettings_blockAdsToggleFlips() {
        harness.launchBrowser()

        harness.openMenuAndTapText(SETTINGS_TEXT)
        assertNotNull(
            "Settings never opened from the menu",
            harness.device.wait(
                Until.findObject(By.textContains(SEARCH_ENGINE_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        val shieldsRow = harness.scrollToAndFind(By.textContains(SHIELDS_TEXT))
        assertNotNull("Shields row not found in Settings", shieldsRow)
        harness.clickCenter(shieldsRow!!)
        assertNotNull(
            "Shields screen never opened from Settings",
            harness.scrollToAndFind(By.textContains(BLOCK_TRACKERS_TEXT)),
        )

        harness.toggleSwitchAndVerify(BLOCK_TRACKERS_TEXT)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun f_settingsSearchEngine_pickBing_engineLabelAndHintUpdate() {
        harness.launchBrowser()

        harness.openMenuAndTapText(SETTINGS_TEXT)
        harness.clickTextContains(SEARCH_ENGINE_TEXT)
        val bingOption = harness.scrollDialogToAndFind(By.textContains(BING_TEXT))
        assertNotNull("search-engine picker never showed Bing", bingOption)
        harness.clickCenter(bingOption!!)

        assertNotNull(
            "Settings never showed the picked search engine",
            harness.device.wait(Until.findObject(By.textContains(BING_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        harness.device.pressBack()
        harness.waitForBrowserChromeReady()
        assertNotNull(
            "omnibox hint never named the picked engine",
            harness.device.wait(Until.findObject(By.text(BING_HINT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val HISTORY_TEXT = "History"
        private const val DOWNLOADS_TEXT = "Downloads"
        private const val NO_DOWNLOADS_TEXT = "No downloads"
        private const val BOOKMARKS_TEXT = "Bookmarks"
        private const val NEW_FOLDER_TEXT = "New folder"
        private const val CREATE_TEXT = "Create"
        private const val FOLDER_NAME = "E2E Gap Folder"
        private const val SITE_DATA_TEXT = "Site data"
        private const val NO_SITE_DATA_TEXT = "No site data"
        private const val INSTALLED_APPS_TEXT = "Installed apps"
        private const val NO_INSTALLED_APPS_TEXT = "No installed apps"
        private const val NO_INSTALLED_APPS_HINT = "Install a site from the browser menu."
        private const val SETTINGS_TEXT = "Settings"
        private const val SEARCH_ENGINE_TEXT = "Search engine"
        private const val BING_TEXT = "Bing"
        private const val BING_HINT = "Search with Bing or enter address"
        private const val SHIELDS_TEXT = "Shields"
        private const val BLOCK_TRACKERS_TEXT = "Block ads and trackers"
    }
}
