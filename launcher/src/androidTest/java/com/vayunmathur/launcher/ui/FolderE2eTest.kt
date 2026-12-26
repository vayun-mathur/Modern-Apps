package com.vayunmathur.launcher.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.LauncherItemType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for workspace folders (`FolderContent`, `LauncherRepository` folder lifecycle):
 * - Creating a folder by merging two apps, verifying its accessibility description and label.
 * - Opening the folder overlay, confirming all child items render inside, and dismissing via
 *   Back and via tapping the scrim outside the sheet.
 * - Renaming a folder via the in-place `"Folder name"` field, committing via IME Done, verifying
 *   persistence across cold relaunch, and reverting/editing the title back.
 * - Adding a third item, reordering children inside the folder, removing children until down to
 *   one item, and verifying automatic folder dissolve/collapse + overlay auto-close.
 * - Deleting a folder removes both the folder and its children from the workspace.
 */
@RunWith(AndroidJUnit4::class)
class FolderE2eTest {
    private lateinit var installedApps: List<InstalledLaunchableApp>
    private lateinit var appA: InstalledLaunchableApp
    private lateinit var appB: InstalledLaunchableApp
    private lateinit var appC: InstalledLaunchableApp

    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = true)
        installedApps = LauncherE2eHarness.discoverInstalledApps()
        appA = LauncherE2eHarness.pickSystemApp(installedApps)
        appB = LauncherE2eHarness.pickRemovableApp(installedApps)
        appC = installedApps.firstOrNull {
            it.componentName != appA.componentName && it.componentName != appB.componentName
        } ?: appA
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = true, markSeeded = false)
    }

    @Test
    fun folderCreateOpenVerifyChildrenAndDismissByBackAndScrim() {
        val folderTitle = "Quick Tools"
        val childATitle = "Child Alpha"
        val childBTitle = "Child Beta"
        val folderId =
            runBlocking {
                val r = LauncherE2eHarness.repo()
                val idA = r.upsert(appA.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = childATitle))
                val idB = r.upsert(appB.toDesktopEntity(screen = 0, cellX = 1, cellY = 0, title = childBTitle))
                val created = r.createFolder(idA, idB) ?: error("createFolder returned null")
                r.setTitle(created, folderTitle)
                created
            }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = folderTitle)

        // Verify folder icon renders with its label and accessibility description.
        assertNotNull("folder label missing", LauncherE2eHarness.waitText(device, folderTitle))
        assertNotNull(
            "folder accessibility description missing",
            LauncherE2eHarness.waitDesc(device, "$folderTitle, folder, 2 items"),
        )

        // Tap folder icon to open FolderContent overlay.
        LauncherE2eHarness.waitText(device, folderTitle)!!.click()
        assertNotNull("Folder name field missing", LauncherE2eHarness.waitText(device, "Folder name"))
        assertNotNull("first folder child missing", LauncherE2eHarness.waitText(device, childATitle))
        assertNotNull("second folder child missing", LauncherE2eHarness.waitText(device, childBTitle))

        // Dismiss via Back.
        device.pressBack()
        assertTrue(
            "folder overlay did not dismiss on Back",
            LauncherE2eHarness.waitTextGone(device, "Folder name"),
        )
        assertNotNull("folder icon missing after Back", LauncherE2eHarness.waitText(device, folderTitle))

        // Re-open folder and dismiss by tapping the scrim outside the centered folder surface.
        LauncherE2eHarness.waitText(device, folderTitle)!!.click()
        assertNotNull(LauncherE2eHarness.waitText(device, "Folder name"))
        device.click(device.displayWidth / 2, (device.displayHeight * 0.08).toInt())
        assertTrue(
            "folder overlay did not dismiss on scrim tap",
            LauncherE2eHarness.waitTextGone(device, "Folder name"),
        )

        runBlocking {
            assertEquals(LauncherItemType.FOLDER, LauncherE2eHarness.repo().get(folderId)?.itemType)
        }
    }

    @Test
    fun folderRenamePersistsAcrossRelaunchAndReverts() {
        val initialTitle = "My Folder"
        val renamedTitle = "Renamed Folder"
        val folderId =
            runBlocking {
                val r = LauncherE2eHarness.repo()
                val idA = r.upsert(appA.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = "First App"))
                val idB = r.upsert(appB.toDesktopEntity(screen = 0, cellX = 1, cellY = 0, title = "Second App"))
                val created = r.createFolder(idA, idB) ?: error("createFolder returned null")
                r.setTitle(created, initialTitle)
                created
            }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = initialTitle)

        // Open folder and rename via the OutlinedTextField ("Folder name").
        LauncherE2eHarness.waitText(device, initialTitle)!!.click()
        assertNotNull(LauncherE2eHarness.waitText(device, "Folder name"))
        val nameField =
            device
                .wait(
                    Until.findObjects(By.clazz(LauncherE2eHarness.EDIT_TEXT_CLASS)),
                    LauncherE2eHarness.CONTENT_TIMEOUT_MS,
                )?.firstOrNull()
        assertNotNull("folder name EditText missing", nameField)
        nameField!!.click()
        SystemClock.sleep(200L)
        nameField.setText(renamedTitle)
        device.pressEnter()
        SystemClock.sleep(400L)

        // Close folder (Back closes IME if open, then closes folder).
        device.pressBack()
        if (device.hasObject(By.text("Folder name"))) {
            device.pressBack()
        }
        assertTrue(LauncherE2eHarness.waitTextGone(device, "Folder name"))
        assertNotNull(
            "renamed folder label missing on workspace",
            LauncherE2eHarness.waitText(device, renamedTitle),
        )
        assertTrue(
            "renamed title did not persist in repository",
            LauncherE2eHarness.waitUntil(LauncherE2eHarness.SHORT_TIMEOUT_MS) {
                runBlocking { LauncherE2eHarness.repo().get(folderId)?.title == renamedTitle }
            },
        )

        // Cold relaunch and verify renamed folder title persists.
        LauncherE2eHarness.launchHome(device, waitForLabel = renamedTitle)
        assertNotNull(
            "renamed folder did not persist after relaunch",
            LauncherE2eHarness.waitText(device, renamedTitle),
        )

        // Re-open folder and revert title back to initialTitle.
        LauncherE2eHarness.waitText(device, renamedTitle)!!.click()
        assertNotNull(LauncherE2eHarness.waitText(device, "Folder name"))
        val editAgain =
            device
                .wait(
                    Until.findObjects(By.clazz(LauncherE2eHarness.EDIT_TEXT_CLASS)),
                    LauncherE2eHarness.CONTENT_TIMEOUT_MS,
                )?.firstOrNull()
        assertNotNull(editAgain)
        editAgain!!.click()
        SystemClock.sleep(200L)
        editAgain.setText(initialTitle)
        device.pressEnter()
        SystemClock.sleep(400L)
        device.pressBack()
        if (device.hasObject(By.text("Folder name"))) {
            device.pressBack()
        }
        assertNotNull(
            "reverted folder label missing on workspace",
            LauncherE2eHarness.waitText(device, initialTitle),
        )
        assertEquals(
            initialTitle,
            runBlocking { LauncherE2eHarness.repo().get(folderId)?.title },
        )
    }

    @Test
    fun folderAddChildReorderAndDissolveWhenDownToOneItem() {
        val folderTitle = "Dynamic Group"
        val childATitle = "Slot One"
        val childBTitle = "Slot Two"
        val childCTitle = "Slot Three"
        val (folderId, idA, idB, idC) =
            runBlocking {
                val r = LauncherE2eHarness.repo()
                val a = r.upsert(appA.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = childATitle))
                val b = r.upsert(appB.toDesktopEntity(screen = 0, cellX = 1, cellY = 0, title = childBTitle))
                val c = r.upsert(appC.toDesktopEntity(screen = 0, cellX = 2, cellY = 0, title = childCTitle))
                val f = r.createFolder(a, b) ?: error("createFolder returned null")
                r.setTitle(f, folderTitle)
                FolderFixture(f, a, b, c)
            }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = folderTitle)

        // Add third child into the folder and verify live UI + repo update.
        runBlocking { LauncherE2eHarness.repo().addToFolder(folderId, idC) }
        assertNotNull(
            "folder description did not update to 3 items",
            LauncherE2eHarness.waitDesc(device, "$folderTitle, folder, 3 items"),
        )

        // Open folder and verify all three children appear.
        LauncherE2eHarness.waitText(device, folderTitle)!!.click()
        assertNotNull(LauncherE2eHarness.waitText(device, childATitle))
        assertNotNull(LauncherE2eHarness.waitText(device, childBTitle))
        assertNotNull(LauncherE2eHarness.waitText(device, childCTitle))

        // Reorder idC to rank 0 and verify persisted order.
        runBlocking {
            val r = LauncherE2eHarness.repo()
            r.reorderInFolder(folderId, idC, 0)
            val ordered = r.getFolderChildren(folderId).sortedBy { it.rank }.map { it.id }
            assertEquals(listOf(idC, idA, idB), ordered)
        }

        // Remove one child (down to 2) -> folder remains open with 2 children.
        runBlocking { LauncherE2eHarness.repo().remove(idA) }
        assertTrue(LauncherE2eHarness.waitTextGone(device, childATitle))
        assertNotNull(LauncherE2eHarness.waitText(device, childBTitle))
        assertNotNull(LauncherE2eHarness.waitText(device, childCTitle))

        // Remove a second child (down to 1) -> folder dissolves, overlay auto-closes, and the
        // surviving child (childCTitle) is promoted back onto the desktop workspace!
        runBlocking { LauncherE2eHarness.repo().remove(idB) }
        assertTrue(
            "folder overlay must auto-close when folder dissolves",
            LauncherE2eHarness.waitTextGone(device, "Folder name"),
        )
        assertNotNull(
            "surviving child should appear directly on the desktop after folder dissolve",
            LauncherE2eHarness.waitText(device, childCTitle),
        )
        runBlocking {
            val r = LauncherE2eHarness.repo()
            assertNull("dissolved folder row should be deleted", r.get(folderId))
            assertEquals(ContainerRef.Desktop, r.get(idC)?.container)
        }
    }

    @Test
    fun folderDeleteRemovesFolderAndChildrenFromWorkspace() {
        val folderTitle = "Removable Folder"
        val anchorTitle = "Keep Anchor"
        val (folderId, idA, idB) =
            runBlocking {
                val r = LauncherE2eHarness.repo()
                val anchor = r.upsert(appA.toDesktopEntity(screen = 0, cellX = 3, cellY = 0, title = anchorTitle))
                val a = r.upsert(appA.toDesktopEntity(screen = 0, cellX = 0, cellY = 0, title = "Gone One"))
                val b = r.upsert(appB.toDesktopEntity(screen = 0, cellX = 1, cellY = 0, title = "Gone Two"))
                val f = r.createFolder(a, b) ?: error("createFolder returned null")
                r.setTitle(f, folderTitle)
                assertNotNull(anchor)
                Triple(f, a, b)
            }

        val device = LauncherE2eHarness.device()
        LauncherE2eHarness.launchHome(device, waitForLabel = folderTitle)

        // Delete the folder and confirm both the folder and its children vanish live.
        runBlocking { LauncherE2eHarness.repo().remove(folderId) }
        assertTrue(
            "deleted folder still visible on workspace",
            LauncherE2eHarness.waitTextGone(device, folderTitle),
        )
        assertNotNull("unrelated workspace anchor should remain", LauncherE2eHarness.waitText(device, anchorTitle))
        runBlocking {
            val r = LauncherE2eHarness.repo()
            assertNull(r.get(folderId))
            assertNull(r.get(idA))
            assertNull(r.get(idB))
        }
    }

    private data class FolderFixture(
        val folderId: Long,
        val idA: Long,
        val idB: Long,
        val idC: Long,
    )
}
