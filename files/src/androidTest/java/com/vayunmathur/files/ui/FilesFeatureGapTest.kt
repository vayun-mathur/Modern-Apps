package com.vayunmathur.files.ui

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vayunmathur.files.platform.UnzipWorker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/**
 * Feature E2E tests for `:files`:
 * - Archive creation dialog (Cancel & Confirm via ZipWorker) and read-only zip browsing
 * - Nested zip archive browsing (entering inner folder, Back, breadcrumb exit)
 * - Extract menu gating (single zip only) & real UnzipWorker extraction into listing
 * - Properties dialog for both a file and a folder
 * - Optimize Space dialog gating (positive uniform PNG + Cancel; negative non-media & mixed)
 * - Built-in TextEditorActivity view, edit toggle, Done editing, and Save to disk
 */
@RunWith(AndroidJUnit4::class)
class FilesFeatureGapTest {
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
    fun archiveDialog_cancelAndConfirm_createsZipAndOpensReadOnly() {
        harness.writeDeterministicFile(harness.sandboxDir, "pack_me.txt", "zip-payload-1")
        harness.openSandbox()
        harness.waitItem("pack_me.txt")

        // Cancel path: ArchiveDialog dismisses with no zip written.
        harness.longPressItem("pack_me.txt")
        harness.openOverflowAndClick(FilesE2eHarness.ARCHIVE_ITEM)
        harness.waitText(FilesE2eHarness.ARCHIVE_DIALOG_TITLE)
        harness.waitText("pack_me.txt.zip")
        harness.clickDialogConfirm(FilesE2eHarness.CANCEL_BUTTON)
        harness.waitTextGone(FilesE2eHarness.ARCHIVE_DIALOG_TITLE)
        assertFalse(File(harness.sandboxDir, "pack_me.txt.zip").exists())

        // Confirm path: ZipWorker creates bundle.zip and lists it.
        harness.openOverflowAndClick(FilesE2eHarness.ARCHIVE_ITEM)
        harness.waitText(FilesE2eHarness.ARCHIVE_DIALOG_TITLE)
        harness.setEditText("bundle.zip")
        harness.clickDialogConfirm(FilesE2eHarness.ARCHIVE_ITEM)

        val zipFile = File(harness.sandboxDir, "bundle.zip")
        harness.waitUntil(timeoutMs = 20_000L, message = "bundle.zip was never created by ZipWorker") {
            zipFile.isFile && zipFile.length() > 0L
        }
        ZipFile(zipFile).use { zf ->
            assertTrue(
                "bundle.zip must contain pack_me.txt",
                zf.getEntry("pack_me.txt") != null,
            )
        }

        // Open the newly archived zip in the UI and verify read-only browsing.
        // Both bundle.zip and pack_me.txt exist in the parent folder, so wait until bundle.zip
        // moves into the top-bar breadcrumb (Route.Zip active) before tapping pack_me.txt.
        harness.waitItem("bundle.zip").click()
        val topBarCeiling = harness.device.displayHeight / 6
        harness.waitUntil(message = "bundle.zip breadcrumb never appeared in top bar") {
            harness.device.findObjects(By.text("bundle.zip")).orEmpty().any {
                it.visibleBounds.top < topBarCeiling
            }
        }
        harness.waitItem("pack_me.txt")

        // Tapping a file inside a zip reports read-only hint instead of launching external viewer.
        harness.waitItem("pack_me.txt").click()
        harness.waitText(FilesE2eHarness.ZIP_BROWSE_ONLY_MSG)

        // Read-only zip overflow hides create & select-all actions.
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.SORT_NAME)
        assertNull(
            "zip overflow must hide 'New folder'",
            harness.waitFor(
                By.text(FilesE2eHarness.NEW_FOLDER_ITEM),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        assertNull(
            "zip overflow must hide 'Select all'",
            harness.device.findObject(By.text(FilesE2eHarness.SELECT_ALL_ITEM)),
        )
        harness.device.pressBack()
        harness.waitTextGone(FilesE2eHarness.SORT_NAME)

        // Tap parent real-folder breadcrumb to exit zip mode.
        harness.waitText(FilesE2eHarness.SANDBOX_DIR_NAME).click()
        harness.waitItem("bundle.zip")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun zipOpen_nestedArchive_browsesSubfolderAndExitsViaBreadcrumb() {
        val zipFile = File(harness.sandboxDir, "nested_e2e.zip")
        harness.createDeterministicZip(
            zipFile = zipFile,
            entries =
                mapOf(
                    "root_entry.txt" to "root-data",
                    "inner_dir/deep_entry.txt" to "deep-data",
                ),
        )

        harness.openSandbox()
        harness.waitItem("nested_e2e.zip").click()

        harness.waitText("nested_e2e.zip")
        harness.waitItem("inner_dir")
        harness.waitItem("root_entry.txt")

        // Descend into zip-internal directory.
        harness.waitItem("inner_dir").click()
        harness.waitItem("deep_entry.txt")

        // Back pops one zip level back to archive root.
        harness.device.pressBack()
        harness.waitItem("root_entry.txt")

        // Breadcrumb returns to real directory.
        harness.waitText(FilesE2eHarness.SANDBOX_DIR_NAME).click()
        harness.waitItem("nested_e2e.zip")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun extractAction_gatedToSingleZip_andUnzipWorkerExtractsIntoListing() {
        val zipFile = File(harness.sandboxDir, "extract_me.zip")
        harness.createDeterministicZip(
            zipFile = zipFile,
            entries =
                mapOf(
                    "extracted_alpha.txt" to "alpha-payload",
                    "extracted_sub/beta.txt" to "beta-payload",
                ),
        )
        harness.writeDeterministicFile(harness.sandboxDir, "plain_note.txt", "not-a-zip")
        val destDir = File(harness.sandboxDir, "ExtractedOut").apply { mkdirs() }

        harness.openSandbox()
        harness.waitItem("plain_note.txt")
        harness.waitItem("extract_me.zip")

        // Non-zip selection must NOT offer Extract.
        harness.longPressItem("plain_note.txt")
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.COPY_ITEM)
        assertNull(
            "Extract must stay hidden for non-zip files",
            harness.device.wait(
                Until.findObject(By.text(FilesE2eHarness.EXTRACT_ITEM)),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        harness.device.pressBack()
        harness.waitDesc(FilesE2eHarness.CLEAR_SELECTION_DESC).click()

        // Single zip selection MUST offer Extract.
        harness.longPressItem("extract_me.zip")
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.EXTRACT_ITEM)
        harness.device.pressBack()
        harness.waitDesc(FilesE2eHarness.CLEAR_SELECTION_DESC).click()

        // Run UnzipWorker through WorkManager into ExtractedOut and verify UI lists extracted tree.
        val request =
            OneTimeWorkRequestBuilder<UnzipWorker>()
                .setInputData(
                    workDataOf(
                        "zip_path" to zipFile.absolutePath,
                        "dest_path" to destDir.absolutePath,
                    ),
                ).build()
        val wm = WorkManager.getInstance(harness.targetContext)
        wm.enqueue(request)
        harness.waitUntil(timeoutMs = 20_000L, message = "UnzipWorker did not succeed") {
            wm.getWorkInfoById(request.id).get()?.state == WorkInfo.State.SUCCEEDED
        }
        assertEquals("alpha-payload", File(destDir, "extracted_alpha.txt").readText())
        assertEquals("beta-payload", File(destDir, "extracted_sub/beta.txt").readText())

        harness.enterDirectory("ExtractedOut")
        harness.waitItem("extracted_alpha.txt")
        harness.enterDirectory("extracted_sub")
        harness.waitItem("beta.txt")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun propertiesDialog_forFileAndFolder_showsMetadataAndCloses() {
        harness.writeDeterministicFile(harness.sandboxDir, "meta_file.txt", "hello metadata")
        val metaDir = File(harness.sandboxDir, "MetaFolder").apply { mkdirs() }
        harness.writeDeterministicFile(metaDir, "child_1.txt", "1")
        harness.writeDeterministicFile(metaDir, "child_2.txt", "2")

        harness.openSandbox()
        harness.waitItem("meta_file.txt")
        harness.waitItem("MetaFolder")

        // File properties: title, Path, Type=File, Size, Modified, Close.
        harness.longPressItem("meta_file.txt")
        harness.openOverflowAndClick(FilesE2eHarness.PROPERTIES_ITEM)
        harness.waitText("meta_file.txt")
        harness.waitText("Path")
        harness.waitText("Type")
        harness.waitText("File")
        harness.waitText("Size")
        harness.waitText("Modified")
        harness.clickDialogConfirm(FilesE2eHarness.CLOSE_BUTTON)
        harness.waitTextGone("Modified")
        harness.waitDesc(FilesE2eHarness.CLEAR_SELECTION_DESC).click()

        // Folder properties: title, Path, Type=Folder, Contents=2, Modified, Close.
        harness.longPressItem("MetaFolder")
        harness.openOverflowAndClick(FilesE2eHarness.PROPERTIES_ITEM)
        harness.waitText("MetaFolder")
        harness.waitText("Folder")
        harness.waitText("Contents")
        harness.waitText("2")
        harness.clickDialogConfirm(FilesE2eHarness.CLOSE_BUTTON)
        harness.waitTextGone("Contents")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun optimizeSpace_uniformPhotoShowsDialog_nonMediaAndMixedHideOption() {
        harness.createDeterministicPng(File(harness.sandboxDir, "sample_photo.png"))
        harness.writeDeterministicFile(harness.sandboxDir, "sample_note.txt", "plain text")

        harness.openSandbox()
        harness.waitItem("sample_photo.png")
        harness.waitItem("sample_note.txt")

        // Non-media selection hides Optimize space.
        harness.longPressItem("sample_note.txt")
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.COPY_ITEM)
        assertNull(
            "Optimize space must stay hidden for non-media files",
            harness.device.wait(
                Until.findObject(By.text(FilesE2eHarness.OPTIMIZE_SPACE_ITEM)),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        harness.device.pressBack()

        // Mixed selection (text + photo) also hides Optimize space.
        harness.waitItem("sample_photo.png").click()
        harness.openOverflowMenu()
        harness.waitText(FilesE2eHarness.COPY_ITEM)
        assertNull(
            "Optimize space must stay hidden for mixed media/text selection",
            harness.device.wait(
                Until.findObject(By.text(FilesE2eHarness.OPTIMIZE_SPACE_ITEM)),
                FilesE2eHarness.SHORT_WAIT_MS,
            ),
        )
        harness.device.pressBack()

        // Deselect the text file, leaving a uniform photo selection: Optimize space appears.
        harness.waitItem("sample_note.txt").click()
        harness.openOverflowAndClick(FilesE2eHarness.OPTIMIZE_SPACE_ITEM)
        harness.waitText(FilesE2eHarness.OPTIMIZE_SPACE_ITEM)
        harness.waitTextContains("Convert 1 photo")
        harness.waitText(FilesE2eHarness.OPTIMIZE_BUTTON)
        harness.clickDialogConfirm(FilesE2eHarness.CANCEL_BUTTON)
        harness.waitTextGone(FilesE2eHarness.OPTIMIZE_BUTTON)
        assertTrue(
            "canceling Optimize Space must keep the original PNG untouched",
            File(harness.sandboxDir, "sample_photo.png").isFile,
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun textEditorActivity_viewEditToggleAndSave_persistsToDisk() {
        val file = harness.writeDeterministicFile(harness.sandboxDir, "editable_e2e.txt", "initial text")
        val uri =
            FileProvider.getUriForFile(
                harness.targetContext,
                "${harness.packageName}.fileprovider",
                file,
            )
        val intent =
            Intent(harness.targetContext, TextEditorActivity::class.java).apply {
                action = Intent.ACTION_EDIT
                setDataAndType(uri, "text/plain")
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        harness.targetContext.startActivity(intent)

        harness.waitText("editable_e2e.txt")
        harness.waitText("initial text")

        // Enter edit mode: unchanged content exposes "Done editing".
        harness.waitDesc(FilesE2eHarness.EDIT_DESC).click()
        harness.waitDesc(FilesE2eHarness.DONE_EDITING_DESC)

        // Modify content: Save icon replaces Done editing; tapping Save writes to disk.
        harness.setEditText("updated e2e text")
        harness.waitDesc(FilesE2eHarness.SAVE_DESC).click()
        harness.waitDesc(FilesE2eHarness.EDIT_DESC)
        harness.waitUntil(message = "TextEditorActivity did not persist edited content to disk") {
            file.readText() == "updated e2e text"
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
