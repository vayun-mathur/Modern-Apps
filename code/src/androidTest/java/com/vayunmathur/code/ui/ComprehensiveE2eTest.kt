package com.vayunmathur.code.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Comprehensive workspace, Explorer file-tree, and file/folder CRUD dialog E2E coverage:
 * - Empty and populated file tree states (expand/collapse directories, open file from tree)
 * - Create file & create folder dialogs (both Cancel and Confirm, at root and inside subfolder)
 * - Rename & delete dialogs for both files and folders (both Cancel and Confirm)
 * - End-to-end create -> type -> save -> relaunch persistence
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private lateinit var harness: CodeE2eHarness

    @Before
    fun setUp() {
        harness = CodeE2eHarness()
        harness.resetState()
    }

    @After
    fun tearDown() {
        harness.cleanup()
    }

    @Test
    fun fileTree_emptyState_and_expandCollapseOpenFile() {
        harness.seedWorkspace(
            files =
                mapOf(
                    "Root.kt" to "val rootVal = 1\n",
                    "pkg/Nested.kt" to "val nestedVal = 99\n",
                ),
            openFolderInPrefs = false,
        )

        // Empty workspace state in FileTreePane.
        harness.launch(expectedReadyText = "No file open")
        harness.openDrawer()
        harness.waitText("Explorer")
        harness.waitText("No folder opened")
        harness.waitText("Open folder")
        harness.waitText("Open file")

        // Open workspace from drawer header Open folder button.
        harness.clickDesc("Open folder")
        harness.waitText("Open this folder")
        harness.scrollToText(CodeE2eHarness.WORKSPACE_NAME).click()
        harness.waitText("pkg")
        harness.clickText("Open this folder")
        harness.waitText("No file open")

        // Populated tree: expand/collapse subdirectory and open nested file.
        harness.openDrawer()
        harness.waitText(CodeE2eHarness.WORKSPACE_NAME)
        harness.waitText("pkg")
        harness.waitText("Root.kt")
        assertFalse("nested file should be hidden while collapsed", harness.hasText("Nested.kt"))

        // Expand 'pkg'.
        harness.clickText("pkg")
        harness.waitText("Nested.kt")

        // Collapse 'pkg'.
        harness.clickText("pkg")
        harness.waitGoneText("Nested.kt")

        // Re-expand and open 'Nested.kt'; tapping a file closes the drawer and opens the tab.
        harness.clickText("pkg")
        harness.clickText("Nested.kt")
        harness.waitText("Kotlin")
        val editor = harness.editorField()
        assertTrue(
            "expected nested file content in editor, got '${editor.text}'",
            editor.text.orEmpty().contains("nestedVal = 99"),
        )
    }

    @Test
    fun createFileAndFolderDialogs_cancelAndConfirm() {
        val dir =
            harness.seedWorkspace(
                files = mapOf("Seed.kt" to "val seed = 0\n"),
                openFolderInPrefs = true,
            )

        harness.launch(expectedReadyText = "No file open")
        harness.openDrawer()
        harness.waitText("Seed.kt")

        // Create file: Cancel must NOT create the file.
        harness.clickDesc("New file")
        harness.waitText("New file")
        harness.setEditText(0, "cancelled.kt")
        harness.clickActionText("Cancel")
        harness.waitGoneText("New file")
        assertFalse(File(dir, "cancelled.kt").exists())
        assertFalse(harness.hasText("cancelled.kt"))

        // Create file: Confirm creates the file on disk, shows it in tree, and opens it.
        harness.clickDesc("New file")
        harness.waitText("New file")
        harness.setEditText(0, "created.kt")
        harness.clickActionText("Create")
        harness.waitText("created.kt")
        harness.waitCondition("created.kt never appeared on disk") { File(dir, "created.kt").isFile }

        // Create folder: Cancel must NOT create the folder.
        harness.clickDesc("New folder")
        harness.waitText("New folder")
        harness.setEditText(0, "cancelled_dir")
        harness.clickActionText("Cancel")
        harness.waitGoneText("New folder")
        assertFalse(File(dir, "cancelled_dir").exists())
        assertFalse(harness.hasText("cancelled_dir"))

        // Create folder: Confirm creates the folder on disk and shows it in tree.
        harness.clickDesc("New folder")
        harness.waitText("New folder")
        harness.setEditText(0, "created_dir")
        harness.clickActionText("Create")
        harness.waitText("created_dir")
        harness.waitCondition("created_dir never appeared on disk") { File(dir, "created_dir").isDirectory }

        // Subdirectory overflow menu -> New file inside created_dir (Confirm).
        harness.openTreeRowMenu("created_dir")
        harness.clickActionText("New file")
        harness.waitText("Create")
        harness.setEditText(0, "inside.kt")
        harness.clickActionText("Create")
        harness.waitText("inside.kt")
        harness.waitCondition("created_dir/inside.kt never appeared on disk") {
            File(dir, "created_dir/inside.kt").isFile
        }
    }

    @Test
    fun renameAndDeleteDialogs_filesAndFolders_cancelAndConfirm() {
        val dir =
            harness.seedWorkspace(
                files =
                    mapOf(
                        "Alpha.kt" to "val alpha = 1\n",
                        "sub/Child.kt" to "val child = 2\n",
                    ),
                openFolderInPrefs = true,
            )

        harness.launch(expectedReadyText = "No file open")
        harness.openDrawer()
        harness.waitText("Alpha.kt")
        harness.waitText("sub")

        // Rename file: Cancel leaves name unchanged.
        harness.openTreeRowMenu("Alpha.kt")
        harness.clickActionText("Rename")
        harness.waitText("Rename")
        harness.setEditText(0, "Ignored.kt")
        harness.clickActionText("Cancel")
        harness.waitText("Alpha.kt")
        assertTrue(File(dir, "Alpha.kt").isFile)
        assertFalse(File(dir, "Ignored.kt").exists())

        // Rename file: Confirm renames on disk and in tree.
        harness.openTreeRowMenu("Alpha.kt")
        harness.clickActionText("Rename")
        harness.waitText("Rename")
        harness.setEditText(0, "Renamed.kt")
        harness.clickActionText("Rename")
        harness.waitText("Renamed.kt")
        harness.waitCondition("Renamed.kt not on disk") {
            File(dir, "Renamed.kt").isFile && !File(dir, "Alpha.kt").exists()
        }

        // Rename folder: Cancel then Confirm.
        harness.openTreeRowMenu("sub")
        harness.clickActionText("Rename")
        harness.setEditText(0, "sub_cancel")
        harness.clickActionText("Cancel")
        assertTrue(File(dir, "sub").isDirectory)

        harness.openTreeRowMenu("sub")
        harness.clickActionText("Rename")
        harness.setEditText(0, "sub_renamed")
        harness.clickActionText("Rename")
        harness.waitText("sub_renamed")
        harness.waitCondition("sub_renamed not on disk") {
            File(dir, "sub_renamed").isDirectory && !File(dir, "sub").exists()
        }

        // Delete file: Cancel preserves file; Confirm deletes from tree & disk.
        harness.openTreeRowMenu("Renamed.kt")
        harness.clickActionText("Delete")
        harness.waitText("Delete \"Renamed.kt\"?")
        harness.waitText("This cannot be undone.")
        harness.clickActionText("Cancel")
        harness.waitText("Renamed.kt")
        assertTrue(File(dir, "Renamed.kt").isFile)

        harness.openTreeRowMenu("Renamed.kt")
        harness.clickActionText("Delete")
        harness.waitText("Delete \"Renamed.kt\"?")
        harness.clickActionText("Delete")
        harness.waitGoneText("Renamed.kt")
        harness.waitCondition("Renamed.kt still on disk") { !File(dir, "Renamed.kt").exists() }

        // Delete folder: Cancel preserves folder; Confirm removes recursively.
        harness.openTreeRowMenu("sub_renamed")
        harness.clickActionText("Delete")
        harness.waitText("Delete \"sub_renamed\"?")
        harness.clickActionText("Cancel")
        harness.waitText("sub_renamed")
        assertTrue(File(dir, "sub_renamed").isDirectory)

        harness.openTreeRowMenu("sub_renamed")
        harness.clickActionText("Delete")
        harness.waitText("Delete \"sub_renamed\"?")
        harness.clickActionText("Delete")
        harness.waitGoneText("sub_renamed")
        harness.waitCondition("sub_renamed still on disk") { !File(dir, "sub_renamed").exists() }
    }

    @Test
    fun createFile_typeSave_reopenContentPersists() {
        val dir =
            harness.seedWorkspace(
                files = mapOf("Anchor.kt" to "val anchor = 1\n"),
                openFolderInPrefs = true,
            )

        harness.launch(expectedReadyText = "No file open")
        harness.openDrawer()
        harness.waitText("Anchor.kt")

        // Create file via UI dialog; createFile opens the new tab immediately, then close drawer.
        harness.clickDesc("New file")
        harness.waitText("Create")
        harness.setEditText(0, "e2e_note.kt")
        harness.clickActionText("Create")
        harness.waitText("e2e_note.kt")
        harness.closeDrawer()
        harness.waitDesc("Close e2e_note.kt")

        // Edit in the CodeEditor BasicTextField and explicitly save.
        val editor = harness.editorField()
        editor.click()
        editor.text = "val greeting = \"hello e2e\""
        harness.device.waitForIdle()

        harness.waitCondition("Save button never enabled after edit") {
            harness.waitButtonByDesc("Save").isEnabled
        }
        harness.clickDesc("Save")
        harness.waitCondition("edited file never persisted to disk") {
            val file = File(dir, "e2e_note.kt")
            file.isFile && file.readText(Charsets.UTF_8).contains("hello e2e")
        }

        // Relaunch and confirm session restore reopens e2e_note.kt with persisted text.
        harness.launch(expectedReadyText = "e2e_note.kt")
        val restored = harness.editorField()
        assertTrue(
            "expected persisted content after relaunch, got '${restored.text}'",
            restored.text.orEmpty().contains("hello e2e"),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
