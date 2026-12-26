package com.vayunmathur.files.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.Until
import com.vayunmathur.files.data.FilesPrefs
import com.vayunmathur.files.platform.SortBy
import com.vayunmathur.files.platform.ViewMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * E2E tests for sort options, view mode, hidden-files toggle, bookmarks/favorites,
 * and `FilesPrefs` persistence across app relaunches.
 */
@RunWith(AndroidJUnit4::class)
class FilesTogglesAndBookmarksTest {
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
    fun sortMenu_allKeysAndDirections_reorderListingAndPersist() {
        // Three deterministic files with distinct order under Name, Size, Date, and Type.
        harness.writeDeterministicFile(
            harness.sandboxDir,
            "alpha.zz",
            "a".repeat(300),
            modifiedMs = FilesE2eHarness.FIXED_EPOCH_MS + 200_000L,
        )
        harness.writeDeterministicFile(
            harness.sandboxDir,
            "mid.mm",
            "m".repeat(100),
            modifiedMs = FilesE2eHarness.FIXED_EPOCH_MS + 300_000L,
        )
        harness.writeDeterministicFile(
            harness.sandboxDir,
            "zeta.aa",
            "z".repeat(200),
            modifiedMs = FilesE2eHarness.FIXED_EPOCH_MS + 100_000L,
        )

        harness.openSandbox()
        // Default: Name Ascending -> alpha.zz, mid.mm, zeta.aa.
        assertVerticalOrder("alpha.zz", "mid.mm", "zeta.aa")

        // Name Descending -> zeta.aa, mid.mm, alpha.zz.
        harness.openOverflowAndClick(FilesE2eHarness.SORT_DESCENDING)
        assertVerticalOrder("zeta.aa", "mid.mm", "alpha.zz")

        // Size Ascending -> mid.mm (100 B), zeta.aa (200 B), alpha.zz (300 B).
        harness.openOverflowAndClick(FilesE2eHarness.SORT_SIZE)
        harness.openOverflowAndClick(FilesE2eHarness.SORT_ASCENDING)
        assertVerticalOrder("mid.mm", "zeta.aa", "alpha.zz")

        // Date Descending -> mid.mm (+300s), alpha.zz (+200s), zeta.aa (+100s).
        harness.openOverflowAndClick(FilesE2eHarness.SORT_DATE)
        harness.openOverflowAndClick(FilesE2eHarness.SORT_DESCENDING)
        assertVerticalOrder("mid.mm", "alpha.zz", "zeta.aa")

        // Type Ascending -> zeta.aa (.aa), mid.mm (.mm), alpha.zz (.zz).
        harness.openOverflowAndClick(FilesE2eHarness.SORT_TYPE)
        harness.openOverflowAndClick(FilesE2eHarness.SORT_ASCENDING)
        assertVerticalOrder("zeta.aa", "mid.mm", "alpha.zz")

        val prefs = FilesPrefs(harness.targetContext)
        assertEquals(SortBy.TYPE, prefs.sortBy)
        assertTrue(prefs.sortAscending)

        // Relaunch app and verify sort preference persists.
        harness.openSandbox()
        assertVerticalOrder("zeta.aa", "mid.mm", "alpha.zz")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun viewModeToggle_switchesBetweenListAndGridAndPersists() {
        harness.writeDeterministicFile(harness.sandboxDir, "grid_a.txt", "a")
        harness.writeDeterministicFile(harness.sandboxDir, "grid_b.txt", "b")
        harness.writeDeterministicFile(harness.sandboxDir, "grid_c.txt", "c")

        harness.openSandbox()
        val listA = harness.waitItem("grid_a.txt").visibleBounds
        val listB = harness.waitItem("grid_b.txt").visibleBounds
        assertTrue(
            "List mode should stack items vertically (a=$listA, b=$listB)",
            listB.top >= listA.bottom - 4,
        )

        // Switch to Grid view.
        harness.openOverflowAndClick(FilesE2eHarness.GRID_VIEW_ITEM)
        harness.waitUntil(message = "Grid view did not place grid_a.txt and grid_b.txt side-by-side") {
            val a = harness.device.findObject(harness.itemSelector("grid_a.txt"))?.visibleBounds
            val b = harness.device.findObject(harness.itemSelector("grid_b.txt"))?.visibleBounds
            a != null && b != null && abs(a.top - b.top) < 30 && b.left > a.left
        }
        assertEquals(ViewMode.GRID, FilesPrefs(harness.targetContext).viewMode)

        // Relaunch and confirm Grid view persists and overflow now offers "List view".
        harness.openSandbox()
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.LIST_VIEW_ITEM)
        harness.clickMenuItem(FilesE2eHarness.LIST_VIEW_ITEM)

        harness.waitUntil(message = "List view did not restore vertical stacking") {
            val a = harness.device.findObject(harness.itemSelector("grid_a.txt"))?.visibleBounds
            val b = harness.device.findObject(harness.itemSelector("grid_b.txt"))?.visibleBounds
            a != null && b != null && b.top >= a.bottom - 4
        }
        assertEquals(ViewMode.LIST, FilesPrefs(harness.targetContext).viewMode)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun hiddenFilesToggle_showsHidesDotfilesAndPersists() {
        harness.writeDeterministicFile(harness.sandboxDir, ".e2e_secret.txt", "hidden")
        harness.writeDeterministicFile(harness.sandboxDir, "visible_doc.txt", "visible")

        harness.openSandbox()
        harness.waitItem("visible_doc.txt")
        assertNull(
            "hidden dotfile must be excluded by default",
            harness.device.wait(
                Until.findObject(harness.itemSelector(".e2e_secret.txt")),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )

        // Enable hidden files.
        harness.openOverflowAndClick(FilesE2eHarness.SHOW_HIDDEN_ITEM)
        harness.waitItem(".e2e_secret.txt")
        assertTrue(FilesPrefs(harness.targetContext).showHidden)

        // Relaunch and confirm hidden files remain visible.
        harness.openSandbox()
        harness.waitItem(".e2e_secret.txt")

        // Disable hidden files again.
        harness.openOverflowAndClick(FilesE2eHarness.HIDE_HIDDEN_ITEM)
        harness.waitItemGone(".e2e_secret.txt")
        harness.waitItem("visible_doc.txt")
        assertFalse(FilesPrefs(harness.targetContext).showHidden)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun bookmarks_addOpenFromHomeAndDrawer_andRemove() {
        val favDir = File(harness.sandboxDir, "FavFolder").apply { mkdirs() }
        harness.writeDeterministicFile(favDir, "inside_fav.txt", "favorite-payload")

        harness.openSandbox()
        harness.waitItem("FavFolder")

        // Add bookmark via folder selection overflow.
        harness.longPressItem("FavFolder")
        harness.openOverflowAndClick(FilesE2eHarness.ADD_BOOKMARK_ITEM)
        harness.waitUntil(message = "FavFolder was not saved in FilesPrefs.bookmarks") {
            favDir.absolutePath in FilesPrefs(harness.targetContext).bookmarks
        }

        // Navigate Home via drawer and verify bookmark appears under Bookmarks section.
        harness.waitDesc(FilesE2eHarness.CLEAR_SELECTION_DESC).click()
        harness.openDrawer()
        harness.clickDrawerItem(FilesE2eHarness.HOME_LABEL)
        harness.waitText(FilesE2eHarness.BOOKMARKS_HEADER)
        harness.waitText("FavFolder")

        // Tap bookmark on Home: jumps directly into FavFolder showing its child file.
        harness.findClickableRow("FavFolder")!!.click()
        harness.waitItem("inside_fav.txt")

        // Verify bookmark also appears inside the Navigation Drawer.
        harness.openDrawer()
        harness.waitText(FilesE2eHarness.BOOKMARKS_HEADER)
        harness.waitText("FavFolder")
        harness.clickDrawerItem(FilesE2eHarness.HOME_LABEL)
        harness.waitText(FilesE2eHarness.BOOKMARKS_HEADER)

        // Remove bookmark on Home and verify it disappears from UI and prefs.
        harness.waitDesc("Remove bookmark FavFolder").click()
        harness.waitTextGone("FavFolder")
        harness.waitUntil(message = "FavFolder remained in FilesPrefs.bookmarks after removal") {
            favDir.absolutePath !in FilesPrefs(harness.targetContext).bookmarks
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun assertVerticalOrder(
        first: String,
        second: String,
        third: String,
    ) {
        harness.waitUntil(message = "expected vertical order [$first, $second, $third]") {
            val top1 =
                harness.device
                    .findObject(harness.itemSelector(first))
                    ?.visibleBounds
                    ?.top
            val top2 =
                harness.device
                    .findObject(harness.itemSelector(second))
                    ?.visibleBounds
                    ?.top
            val top3 =
                harness.device
                    .findObject(harness.itemSelector(third))
                    ?.visibleBounds
                    ?.top
            top1 != null && top2 != null && top3 != null && top1 < top2 && top2 < top3
        }
    }
}
