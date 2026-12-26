package com.vayunmathur.web.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.web.data.DownloadEntry
import com.vayunmathur.web.data.InstalledSite
import com.vayunmathur.web.data.WebRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for library screens and their dialogs:
 * - Bookmarks: empty state, New Folder dialog (Cancel & Confirm), empty folder
 *   filter, Delete Folder dialog (Cancel & Confirm), bookmark current loopback
 *   page, Delete Bookmark dialog (Cancel & Confirm).
 * - History: empty state, recorded loopback visits, searching history via the
 *   omnibox suggestions, Clear History dialog (Cancel & Confirm).
 * - Downloads, Installed Sites, and Site Data: both empty and populated states,
 *   plus per-entry/clear actions back to empty states.
 */
@RunWith(AndroidJUnit4::class)
class LibraryScreensE2eTest {
    private val harness = WebE2eHarness()
    private var server: TestLoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
    }

    @Test
    fun bookmarks_emptyFoldersBookmarkAndDeleteDialogs() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        // Honest empty state.
        harness.openMenuAndTapText(BOOKMARKS_TEXT)
        assertNotNull(
            "Bookmarks empty state never appeared",
            harness.device.wait(Until.findObject(By.text(NO_BOOKMARKS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // New Folder dialog — Cancel leaves no folder created.
        harness.clickDesc(WebE2eHarness.FOLDER_DESC)
        assertNotNull(
            "New folder dialog never opened",
            harness.device.wait(Until.findObject(By.text(NEW_FOLDER_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val cancelField =
            harness.device.wait(
                Until.findObject(By.clazz(WebE2eHarness.EDIT_TEXT_CLASS)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("folder name field missing", cancelField)
        cancelField!!.click()
        cancelField.setText(CANCELLED_FOLDER_NAME)
        harness.clickText(CANCEL_TEXT)
        assertTrue(
            "New folder dialog did not dismiss on Cancel",
            harness.device.wait(Until.gone(By.text(NEW_FOLDER_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "cancelled folder should not appear",
            harness.device.findObject(By.text(CANCELLED_FOLDER_NAME)),
        )

        // New Folder dialog — Confirm creates the folder.
        harness.clickDesc(WebE2eHarness.FOLDER_DESC)
        val confirmField =
            harness.device.wait(
                Until.findObject(By.clazz(WebE2eHarness.EDIT_TEXT_CLASS)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("folder name field missing on second open", confirmField)
        confirmField!!.click()
        confirmField.setText(CREATED_FOLDER_NAME)
        assertNotNull(
            "folder name text did not settle in dialog field",
            harness.device.wait(Until.findObject(By.text(CREATED_FOLDER_NAME)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.clickEnabledText(CREATE_TEXT)
        assertTrue(
            "New folder dialog did not dismiss on Create",
            harness.device.wait(Until.gone(By.text(NEW_FOLDER_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "created folder chip never appeared",
            harness.device.wait(Until.findObject(By.text(CREATED_FOLDER_NAME)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Select folder (first tap) -> shows empty folder state.
        harness.clickText(CREATED_FOLDER_NAME)
        assertNotNull(
            "empty folder message never appeared",
            harness.device.wait(
                Until.findObject(By.text(NO_BOOKMARKS_IN_FOLDER_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Tap selected folder again -> Delete folder -> Cancel preserves folder.
        harness.clickText(CREATED_FOLDER_NAME)
        harness.clickText(DELETE_FOLDER_MENU_TEXT)
        assertNotNull(
            "Delete folder dialog never opened",
            harness.device.wait(
                Until.findObject(By.text(DELETE_FOLDER_DIALOG_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickText(CANCEL_TEXT)
        assertNotNull(
            "folder disappeared after cancelling Delete folder",
            harness.device.wait(Until.findObject(By.text(CREATED_FOLDER_NAME)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Tap selected folder again -> Delete folder -> Confirm removes folder.
        harness.clickText(CREATED_FOLDER_NAME)
        harness.clickText(DELETE_FOLDER_MENU_TEXT)
        harness.clickText(DELETE_TEXT)
        assertTrue(
            "deleted folder chip did not disappear",
            harness.device.wait(Until.gone(By.text(CREATED_FOLDER_NAME)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Return to browser, visit loopback page one, bookmark it, then test Delete Bookmark dialog.
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()
        harness.navigateTo(srv.url("/one"))
        assertNotNull(harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT))
        harness.openMenuAndTapText(ADD_BOOKMARK_TEXT)
        harness.openMenuAndTapText(BOOKMARKS_TEXT)

        val bookmarkRow =
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("bookmarked loopback page never appeared", bookmarkRow)

        // Long-press bookmark -> Delete bookmark dialog -> Cancel keeps bookmark.
        bookmarkRow!!.longClick()
        assertNotNull(
            "Delete bookmark dialog never opened",
            harness.device.wait(
                Until.findObject(By.text(DELETE_BOOKMARK_DIALOG_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickText(CANCEL_TEXT)
        assertNotNull(
            "bookmark disappeared after cancelling delete",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Long-press bookmark -> Delete bookmark dialog -> Confirm deletes bookmark.
        val bookmarkRowAgain =
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("bookmark missing before confirm delete", bookmarkRowAgain)
        bookmarkRowAgain!!.longClick()
        harness.clickText(DELETE_TEXT)
        assertNotNull(
            "Bookmarks empty state did not return after deleting last bookmark",
            harness.device.wait(Until.findObject(By.text(NO_BOOKMARKS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun history_visitSearchInOmniboxAndClearHistoryDialogs() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        // Empty state first.
        harness.openMenuAndTapIcon(WebE2eHarness.HISTORY_DESC)
        assertNotNull(
            "History empty state never appeared",
            harness.device.wait(Until.findObject(By.text(NO_HISTORY_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        // Visit two loopback pages so both are recorded in History.
        harness.navigateTo(srv.url("/one"))
        assertNotNull(harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT))
        harness.navigateTo(srv.url("/two"))
        assertNotNull(harness.waitForWebText(WebE2eHarness.PAGE_TWO_TEXT))

        // Search history via omnibox suggestions.
        val omnibox = harness.openOmniboxEditor()
        omnibox.click()
        omnibox.setText(WebE2eHarness.PAGE_ONE_TITLE)
        assertNotNull(
            "History section never appeared when searching history in omnibox",
            harness.device.wait(Until.findObject(By.text(HISTORY_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "matching loopback history URL never appeared in omnibox suggestions",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.LOOPBACK_HOST)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickDescContains(WebE2eHarness.CLOSE_ADDRESS_BAR_DESC)
        harness.waitForBrowserChromeReady()

        // Open History screen and verify both visits are listed.
        harness.openMenuAndTapIcon(WebE2eHarness.HISTORY_DESC)
        assertNotNull(
            "Loopback One missing in History",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_ONE_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Loopback Two missing in History",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_TWO_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Clear History dialog — Cancel keeps entries.
        harness.clickDesc(WebE2eHarness.DELETE_DESC)
        assertNotNull(
            "Clear history dialog never opened",
            harness.device.wait(
                Until.findObject(By.text(CLEAR_HISTORY_DIALOG_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickText(CANCEL_TEXT)
        assertNotNull(
            "History cleared unexpectedly after Cancel",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.PAGE_TWO_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        // Clear History dialog — Confirm wipes all history.
        harness.clickDesc(WebE2eHarness.DELETE_DESC)
        harness.clickText(CLEAR_TEXT)
        assertNotNull(
            "History empty state did not appear after Clear",
            harness.device.wait(Until.findObject(By.text(NO_HISTORY_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun downloadsInstalledSitesAndSiteData_emptyAndPopulatedStates() {
        val srv =
            TestLoopbackServer().also {
                server = it
                it.start()
            }
        harness.launchBrowser()

        // Verify empty states for Downloads, Installed apps, and Site data.
        harness.openMenuAndTapText(DOWNLOADS_TEXT)
        assertNotNull(
            "No downloads empty state missing",
            harness.device.wait(Until.findObject(By.text(NO_DOWNLOADS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        harness.openMenuAndTapText(INSTALLED_APPS_TEXT)
        assertNotNull(
            "No installed apps empty state missing",
            harness.device.wait(
                Until.findObject(By.text(NO_INSTALLED_APPS_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        harness.openMenuAndTapText(SITE_DATA_TEXT)
        assertNotNull(
            "No site data empty state missing",
            harness.device.wait(Until.findObject(By.text(NO_SITE_DATA_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        // Populate Site Data naturally by visiting a loopback page, then clear that origin.
        harness.navigateTo(srv.url("/one"))
        assertNotNull(harness.waitForWebText(WebE2eHarness.PAGE_ONE_TEXT))
        harness.openMenuAndTapText(SITE_DATA_TEXT)
        assertNotNull(
            "Storage heading missing in populated Site data",
            harness.device.wait(Until.findObject(By.text(STORAGE_HEADING)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "127.0.0.1 origin missing in populated Site data",
            harness.device.wait(
                Until.findObject(By.textContains(WebE2eHarness.LOOPBACK_HOST)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickDescContains(CLEAR_SITE_DATA_DESC_PREFIX)
        assertNotNull(
            "Site data empty state did not return after clearing 127.0.0.1",
            harness.device.wait(Until.findObject(By.text(NO_SITE_DATA_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        // Seed deterministic DownloadEntry & InstalledSite fixtures and verify populated + clear UI.
        val repo = WebRepository.get(harness.targetContext)
        runBlocking {
            repo.downloads.upsert(
                DownloadEntry(
                    url = srv.url("/report.pdf"),
                    fileName = SAMPLE_DOWNLOAD_FILE,
                    mimeType = "application/pdf",
                    contentLength = 4096L,
                    startedAt = FIXED_TIMESTAMP_MS,
                ),
            )
            repo.installed.upsert(
                InstalledSite(
                    id = SAMPLE_PWA_ID,
                    url = srv.url("/one"),
                    title = SAMPLE_PWA_TITLE,
                    origin = "http://127.0.0.1:${srv.port}",
                    installedAt = FIXED_TIMESTAMP_MS,
                ),
            )
        }

        harness.openMenuAndTapText(DOWNLOADS_TEXT)
        assertNotNull(
            "populated download entry never appeared",
            harness.device.wait(
                Until.findObject(By.textContains(SAMPLE_DOWNLOAD_FILE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickDesc(WebE2eHarness.DELETE_DESC)
        assertNotNull(
            "Downloads empty state did not return after clearing downloads",
            harness.device.wait(Until.findObject(By.text(NO_DOWNLOADS_TEXT)), WebE2eHarness.CONTENT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        harness.waitForBrowserChromeReady()

        harness.openMenuAndTapText(INSTALLED_APPS_TEXT)
        assertNotNull(
            "populated installed site never appeared",
            harness.device.wait(
                Until.findObject(By.textContains(SAMPLE_PWA_TITLE)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        harness.clickDescContains(REMOVE_INSTALLED_PREFIX + SAMPLE_PWA_TITLE)
        assertNotNull(
            "Installed apps empty state did not return after removing app",
            harness.device.wait(
                Until.findObject(By.text(NO_INSTALLED_APPS_TEXT)),
                WebE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val FIXED_TIMESTAMP_MS = 1_700_000_000_000L

        private const val BOOKMARKS_TEXT = "Bookmarks"
        private const val ADD_BOOKMARK_TEXT = "Add bookmark"
        private const val NO_BOOKMARKS_TEXT = "No bookmarks yet"
        private const val NO_BOOKMARKS_IN_FOLDER_TEXT = "No bookmarks in this folder"
        private const val NEW_FOLDER_TEXT = "New folder"
        private const val CANCELLED_FOLDER_NAME = "Cancelled Folder"
        private const val CREATED_FOLDER_NAME = "Work Links"
        private const val DELETE_FOLDER_MENU_TEXT = "Delete folder"
        private const val DELETE_FOLDER_DIALOG_TITLE = "Delete folder?"
        private const val DELETE_BOOKMARK_DIALOG_TITLE = "Delete bookmark?"
        private const val CREATE_TEXT = "Create"
        private const val CANCEL_TEXT = "Cancel"
        private const val DELETE_TEXT = "Delete"
        private const val CLEAR_TEXT = "Clear"

        private const val HISTORY_TEXT = "History"
        private const val NO_HISTORY_TEXT = "No history yet"
        private const val CLEAR_HISTORY_DIALOG_TITLE = "Clear history?"

        private const val DOWNLOADS_TEXT = "Downloads"
        private const val NO_DOWNLOADS_TEXT = "No downloads"
        private const val INSTALLED_APPS_TEXT = "Installed apps"
        private const val NO_INSTALLED_APPS_TEXT = "No installed apps"
        private const val SITE_DATA_TEXT = "Site data"
        private const val NO_SITE_DATA_TEXT = "No site data"
        private const val STORAGE_HEADING = "Storage"
        private const val CLEAR_SITE_DATA_DESC_PREFIX = "Clear data for"
        private const val SAMPLE_DOWNLOAD_FILE = "sample-report.pdf"
        private const val SAMPLE_PWA_ID = "e2e-loopback-pwa"
        private const val SAMPLE_PWA_TITLE = "Loopback Notes"
        private const val REMOVE_INSTALLED_PREFIX = "Remove "
    }
}
