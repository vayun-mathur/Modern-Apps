package com.vayunmathur.files.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Write-path, dialog, clipboard, and multi-select E2E tests for `:files`:
 * - Create folder dialog: Cancel (no-op) & Confirm (visible in UI + created on disk)
 * - Create file dialog: Cancel (no-op) & Confirm (visible in UI + created on disk)
 * - Rename dialog: Cancel (unchanged) & Confirm (button click, updates listing + disk)
 * - PermanentDeleteDialog: Cancel (item kept) & Confirm (removed from listing + disk)
 * - Copy/Paste & Clear clipboard bar
 * - Cut/Paste (move across directories)
 * - Multi-select (long-press, tap toggle, multi-select menu gating, Clear selection, Select all + batch delete)
 */
@RunWith(AndroidJUnit4::class)
class FilesWriteEffectTest {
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
    fun createFolderDialog_cancelAndConfirm_updatesListingAndDisk() {
        harness.openSandbox()
        harness.waitText(FilesE2eHarness.EMPTY_FOLDER_STATE)

        // Cancel path: dialog dismisses and no folder is created.
        harness.openOverflowAndClick(FilesE2eHarness.NEW_FOLDER_ITEM)
        harness.waitText(FilesE2eHarness.NEW_FOLDER_ITEM)
        harness.setEditText("CanceledFolder")
        harness.clickDialogConfirm(FilesE2eHarness.CANCEL_BUTTON)
        harness.waitTextGone(FilesE2eHarness.CREATE_BUTTON)
        assertFalse(
            "canceled folder must not be created on disk",
            File(harness.sandboxDir, "CanceledFolder").exists(),
        )
        harness.waitText(FilesE2eHarness.EMPTY_FOLDER_STATE)

        // Confirm path: folder appears in listing and exists on disk.
        harness.openOverflowAndClick(FilesE2eHarness.NEW_FOLDER_ITEM)
        harness.setEditText("CreatedFolder")
        harness.clickDialogConfirm(FilesE2eHarness.CREATE_BUTTON)
        harness.waitItem("CreatedFolder")
        harness.waitUntil(message = "CreatedFolder never appeared on disk") {
            File(harness.sandboxDir, "CreatedFolder").isDirectory
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun createFileDialog_cancelAndConfirm_updatesListingAndDisk() {
        harness.openSandbox()
        harness.waitText(FilesE2eHarness.EMPTY_FOLDER_STATE)

        // Cancel path: prefilled "untitled.txt" must not be created when canceled.
        harness.openOverflowAndClick(FilesE2eHarness.NEW_FILE_ITEM)
        harness.waitText(FilesE2eHarness.NEW_FILE_ITEM)
        harness.waitText("untitled.txt")
        harness.clickDialogConfirm(FilesE2eHarness.CANCEL_BUTTON)
        harness.waitTextGone(FilesE2eHarness.CREATE_BUTTON)
        assertFalse(
            "canceled file must not be created on disk",
            File(harness.sandboxDir, "untitled.txt").exists(),
        )

        // Confirm path: custom file name created in listing and on disk.
        harness.openOverflowAndClick(FilesE2eHarness.NEW_FILE_ITEM)
        harness.setEditText("notes_e2e.txt")
        harness.clickDialogConfirm(FilesE2eHarness.CREATE_BUTTON)
        harness.waitItem("notes_e2e.txt")
        harness.waitUntil(message = "notes_e2e.txt never appeared on disk") {
            File(harness.sandboxDir, "notes_e2e.txt").isFile
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun renameDialog_cancelAndConfirm_updatesListingAndDisk() {
        harness.writeDeterministicFile(harness.sandboxDir, "OriginalNote.txt", "rename-payload")
        harness.openSandbox()
        harness.waitItem("OriginalNote.txt")

        // Cancel path leaves the original name intact.
        harness.longPressItem("OriginalNote.txt")
        harness.openOverflowAndClick(FilesE2eHarness.RENAME_ITEM)
        harness.waitText(FilesE2eHarness.RENAME_ITEM)
        harness.setEditText("CanceledNote.txt")
        harness.clickDialogConfirm(FilesE2eHarness.CANCEL_BUTTON)
        harness.waitTextGone(FilesE2eHarness.CANCEL_BUTTON)
        assertTrue(File(harness.sandboxDir, "OriginalNote.txt").isFile)
        assertFalse(File(harness.sandboxDir, "CanceledNote.txt").exists())

        // Selection remains active after canceling; open Rename again and confirm.
        harness.openOverflowAndClick(FilesE2eHarness.RENAME_ITEM)
        harness.setEditText("RenamedNote.txt")
        harness.clickDialogConfirm(FilesE2eHarness.RENAME_ITEM)

        harness.waitItem("RenamedNote.txt")
        harness.waitItemGone("OriginalNote.txt")
        harness.waitUntil(message = "RenamedNote.txt never materialized on disk") {
            File(harness.sandboxDir, "RenamedNote.txt").isFile &&
                !File(harness.sandboxDir, "OriginalNote.txt").exists()
        }
        assertEquals("rename-payload", File(harness.sandboxDir, "RenamedNote.txt").readText())
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun deleteFlow_permanentDeleteDialog_cancelAndConfirm() {
        File(harness.sandboxDir, "FolderToDelete").mkdirs()
        harness.writeDeterministicFile(harness.sandboxDir, "FileToDelete.txt", "delete-me")
        harness.openSandbox()
        harness.waitItem("FolderToDelete")
        harness.waitItem("FileToDelete.txt")

        // Folder delete: Cancel preserves the folder.
        harness.longPressItem("FolderToDelete")
        harness.waitDesc(FilesE2eHarness.DELETE_DESC).click()
        harness.waitText("Delete 1 item permanently?")
        harness.waitText(FilesE2eHarness.DELETE_PERMANENTLY_MESSAGE)
        harness.clickDialogConfirm(FilesE2eHarness.CANCEL_BUTTON)
        harness.waitTextGone("Delete 1 item permanently?")
        assertTrue(File(harness.sandboxDir, "FolderToDelete").isDirectory)

        // Folder delete: Confirm removes it from listing and disk.
        harness.waitDesc(FilesE2eHarness.DELETE_DESC).click()
        harness.waitText("Delete 1 item permanently?")
        harness.clickDialogConfirm(FilesE2eHarness.DELETE_BUTTON)
        harness.waitItemGone("FolderToDelete")
        harness.waitUntil(message = "FolderToDelete still exists on disk") {
            !File(harness.sandboxDir, "FolderToDelete").exists()
        }

        // Plain text file delete: Confirm removes it and reveals empty folder state.
        harness.longPressItem("FileToDelete.txt")
        harness.waitDesc(FilesE2eHarness.DELETE_DESC).click()
        harness.waitText("Delete 1 item permanently?")
        harness.clickDialogConfirm(FilesE2eHarness.DELETE_BUTTON)
        harness.waitItemGone("FileToDelete.txt")
        harness.waitText(FilesE2eHarness.EMPTY_FOLDER_STATE)
        harness.waitUntil(message = "FileToDelete.txt still exists on disk") {
            !File(harness.sandboxDir, "FileToDelete.txt").exists()
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun copyPasteAndClearClipboard_duplicatesFileIntoDestination() {
        val sourceDir = File(harness.sandboxDir, "CopySource").apply { mkdirs() }
        val destDir = File(harness.sandboxDir, "CopyDest").apply { mkdirs() }
        harness.writeDeterministicFile(sourceDir, "copied_doc.txt", "copy-content-42")

        harness.openSandbox()
        harness.enterDirectory("CopySource")
        harness.waitItem("copied_doc.txt")

        harness.longPressItem("copied_doc.txt")
        harness.openOverflowAndClick(FilesE2eHarness.COPY_ITEM)
        harness.waitText("1 item ready to paste")
        harness.waitText(FilesE2eHarness.PASTE_BUTTON)

        // Navigate up to sandbox, enter destination, paste.
        harness.waitText(FilesE2eHarness.SANDBOX_DIR_NAME).click()
        harness.enterDirectory("CopyDest")
        harness.waitText("1 item ready to paste")
        harness.waitText(FilesE2eHarness.PASTE_BUTTON).click()

        harness.waitItem("copied_doc.txt")
        harness.waitUntil(message = "copied_doc.txt was not copied to CopyDest on disk") {
            File(destDir, "copied_doc.txt").isFile
        }
        assertEquals("copy-content-42", File(destDir, "copied_doc.txt").readText())
        assertTrue("copy must keep the source file intact", File(sourceDir, "copied_doc.txt").isFile)

        // Copy clipboard stays ready until explicitly cleared.
        harness.waitDesc(FilesE2eHarness.CLEAR_CLIPBOARD_DESC).click()
        harness.waitTextGone("1 item ready to paste")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun cutPaste_movesFileBetweenDirectories() {
        val sourceDir = File(harness.sandboxDir, "MoveSource").apply { mkdirs() }
        val destDir = File(harness.sandboxDir, "MoveDest").apply { mkdirs() }
        harness.writeDeterministicFile(sourceDir, "moved_doc.txt", "move-content-99")

        harness.openSandbox()
        harness.enterDirectory("MoveSource")
        harness.waitItem("moved_doc.txt")

        harness.longPressItem("moved_doc.txt")
        harness.openOverflowAndClick(FilesE2eHarness.CUT_ITEM)
        harness.waitText("1 item ready to paste")

        harness.waitText(FilesE2eHarness.SANDBOX_DIR_NAME).click()
        harness.enterDirectory("MoveDest")
        harness.waitText(FilesE2eHarness.PASTE_BUTTON).click()

        harness.waitItem("moved_doc.txt")
        harness.waitTextGone("1 item ready to paste")
        harness.waitUntil(message = "moved_doc.txt was not moved on disk") {
            File(destDir, "moved_doc.txt").isFile && !File(sourceDir, "moved_doc.txt").exists()
        }
        assertEquals("move-content-99", File(destDir, "moved_doc.txt").readText())
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun multiSelect_toggleClearSelectAllAndBatchDelete() {
        harness.writeDeterministicFile(harness.sandboxDir, "batch_a.txt", "a")
        harness.writeDeterministicFile(harness.sandboxDir, "batch_b.txt", "b")
        harness.writeDeterministicFile(harness.sandboxDir, "batch_c.txt", "c")

        harness.openSandbox()
        harness.waitItem("batch_a.txt")
        harness.waitItem("batch_b.txt")
        harness.waitItem("batch_c.txt")

        // Long-press first item, then single-tap second item to multi-select.
        harness.longPressItem("batch_a.txt")
        harness.waitItem("batch_b.txt").click()

        // Multi-item selection keeps Copy/Cut/Archive and hides single-item Rename/Properties.
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.COPY_ITEM)
        harness.waitText(FilesE2eHarness.CUT_ITEM)
        harness.waitText(FilesE2eHarness.ARCHIVE_ITEM)
        assertNull(
            "Rename must hide when multiple items are selected",
            harness.device.wait(
                Until.findObject(By.text(FilesE2eHarness.RENAME_ITEM)),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        assertNull(
            "Properties must hide when multiple items are selected",
            harness.device.findObject(By.text(FilesE2eHarness.PROPERTIES_ITEM)),
        )
        harness.device.pressBack()

        // Clear selection exits selection mode.
        harness.waitDesc(FilesE2eHarness.CLEAR_SELECTION_DESC).click()
        harness.waitDescGone(FilesE2eHarness.CLEAR_SELECTION_DESC)
        harness.waitDesc(FilesE2eHarness.SEARCH_DESC)

        // Select all via directory overflow and delete all 3 items in one batch.
        harness.openOverflowAndClick(FilesE2eHarness.SELECT_ALL_ITEM)
        harness.waitDesc(FilesE2eHarness.CLEAR_SELECTION_DESC)
        harness.waitDesc(FilesE2eHarness.DELETE_DESC).click()
        harness.waitText("Delete 3 items permanently?")
        harness.clickDialogConfirm(FilesE2eHarness.DELETE_BUTTON)

        harness.waitText(FilesE2eHarness.EMPTY_FOLDER_STATE)
        harness.waitUntil(message = "sandbox directory was not emptied after batch delete") {
            harness.sandboxDir
                .listFiles()
                .orEmpty()
                .isEmpty()
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
