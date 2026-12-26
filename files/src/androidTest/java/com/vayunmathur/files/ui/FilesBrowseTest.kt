package com.vayunmathur.files.ui

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Navigation E2E journeys for `:files`:
 * - Internal storage listing chrome & root breadcrumb
 * - Multi-level directory descent, empty folder state ("Nothing here"), Back stack,
 *   and breadcrumb ancestor jump
 * - Modal navigation drawer across Home, Internal storage, all Categories, and Trash
 * - Home category tiles and Trash row (including read-only category overflow check)
 */
@RunWith(AndroidJUnit4::class)
class FilesBrowseTest {
    private lateinit var harness: FilesE2eHarness

    @Before
    fun setUp() {
        harness = FilesE2eHarness()
        harness.grantAllPermissions()
        harness.resetPrefs(hasPromptedNotifications = true)
        harness.prepareSandbox()
    }

    @After
    fun tearDown() {
        harness.cleanupAll()
    }

    @Test
    fun openInternalStorage_showsListing() {
        harness.launchApp(expectHome = true)
        harness.openInternalStorage()

        harness.waitDesc(FilesE2eHarness.SEARCH_DESC)
        harness.waitDesc(FilesE2eHarness.MORE_DESC)
        harness.waitText(Build.MODEL)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun multiLevelNavigation_emptyFolderBackAndBreadcrumbJump() {
        val alpha = File(harness.sandboxDir, "Alpha").apply { mkdirs() }
        val beta = File(alpha, "Beta").apply { mkdirs() }
        File(beta, "EmptyLeaf").mkdirs()
        harness.writeDeterministicFile(harness.sandboxDir, "root_marker.txt", "root")
        harness.writeDeterministicFile(alpha, "alpha_marker.txt", "alpha")
        harness.writeDeterministicFile(beta, "beta_marker.txt", "beta")

        harness.openSandbox()
        harness.waitItem("root_marker.txt")

        harness.enterDirectory("Alpha")
        harness.waitItem("alpha_marker.txt")

        harness.enterDirectory("Beta")
        harness.waitItem("beta_marker.txt")

        harness.enterDirectory("EmptyLeaf")
        harness.waitText(FilesE2eHarness.EMPTY_FOLDER_STATE)

        // System Back pops one level at a time (EmptyLeaf -> Beta).
        harness.device.pressBack()
        harness.waitItem("beta_marker.txt")

        // Tapping an ancestor breadcrumb jumps straight up to the sandbox root.
        harness.waitText(FilesE2eHarness.SANDBOX_DIR_NAME).click()
        harness.waitItem("root_marker.txt")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun navigationDrawer_navigatesAcrossCategoriesTrashStorageAndHome() {
        harness.launchApp(expectHome = true)

        harness.openDrawer()
        harness.waitText(FilesE2eHarness.HOME_LABEL)
        harness.waitText(FilesE2eHarness.INTERNAL_STORAGE_TITLE)
        harness.waitText(FilesE2eHarness.CATEGORIES_HEADER)
        harness.waitText("Images")
        harness.waitText("Videos")
        harness.waitText("Audio")
        harness.waitText("Documents")
        harness.waitText("Downloads")
        harness.waitText(FilesE2eHarness.TRASH_LABEL)

        // Navigate through Categories via drawer.
        harness.clickDrawerItem("Videos")
        harness.waitText("Videos")
        harness.waitDesc(FilesE2eHarness.SEARCH_DESC)

        harness.openDrawer()
        harness.clickDrawerItem("Audio")
        harness.waitText("Audio")
        harness.waitDesc(FilesE2eHarness.SEARCH_DESC)

        harness.openDrawer()
        harness.clickDrawerItem("Documents")
        harness.waitText("Documents")
        harness.waitDesc(FilesE2eHarness.SEARCH_DESC)

        harness.openDrawer()
        harness.clickDrawerItem("Downloads")
        harness.waitDesc(FilesE2eHarness.SEARCH_DESC)

        // Trash screen via drawer.
        harness.openDrawer()
        harness.clickDrawerItem(FilesE2eHarness.TRASH_LABEL)
        harness.waitText(FilesE2eHarness.TRASH_LABEL)
        harness.waitText(FilesE2eHarness.TRASH_AUTO_DELETE_NOTE)

        // Return Home via drawer.
        harness.openDrawer()
        harness.clickDrawerItem(FilesE2eHarness.HOME_LABEL)
        harness.waitText(FilesE2eHarness.CATEGORIES_HEADER)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun homeScreen_categoryAndTrashRows_openExpectedDestinations() {
        harness.launchApp(expectHome = true)

        // Open Images category from Home tile and confirm structural create items are hidden.
        harness.waitText("Images").click()
        harness.waitText("Images")
        harness.waitDesc(FilesE2eHarness.SEARCH_DESC)
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.SORT_NAME)
        assertNull(
            "category listings must hide 'New folder'",
            harness.device.wait(
                Until.findObject(By.text(FilesE2eHarness.NEW_FOLDER_ITEM)),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        assertNull(
            "category listings must hide 'New file'",
            harness.device.findObject(By.text(FilesE2eHarness.NEW_FILE_ITEM)),
        )
        harness.device.pressBack()
        harness.device.pressBack()

        // Back on Home: tap the Trash row.
        harness.waitText(FilesE2eHarness.CATEGORIES_HEADER)
        harness.findClickableRow(FilesE2eHarness.TRASH_LABEL)!!.click()
        harness.waitText(FilesE2eHarness.TRASH_LABEL)
        harness.waitText(FilesE2eHarness.TRASH_AUTO_DELETE_NOTE)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
