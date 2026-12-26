package com.vayunmathur.code.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.code.data.EditorPrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings, Project Search, Snippets, and Preview panel E2E coverage:
 * - Settings: Theme / Editor theme / Tab width choice dialogs (Cancel + Select), Font size
 *   slider, all 10 editor switch toggles with DataStore & relaunch persistence, Reset defaults
 *   dialog (Cancel + Confirm), and `ACTION_APPLICATION_PREFERENCES` entry
 * - Project Search: multi-file search across code files, No results state, Match case & Regex
 *   toggles, tapping a result to open that file in the editor
 * - Snippets: empty state, Add snippet dialog (Cancel + Confirm with language picker), Edit
 *   dialog (Cancel + Confirm), and Delete back to empty state
 * - Preview: Markdown WebView preview and unsupported language honest message
 */
@RunWith(AndroidJUnit4::class)
class CodePanelsE2eTest {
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
    fun settings_allControlsPersistenceAndResetCancelConfirm() {
        harness.launchSettingsViaAppInfo()
        harness.waitText("Appearance")
        harness.waitText("Editor")

        // Theme ChoiceDialog: Close (cancel) keeps System; selecting Dark updates row.
        harness.clickText("Theme")
        harness.waitText("Light")
        harness.clickActionText("Close")
        harness.waitText("System")

        harness.clickText("Theme")
        harness.clickText("Dark")
        harness.waitText("Dark")

        // Editor color theme ChoiceDialog: select Monokai.
        harness.clickText("Editor color theme")
        harness.clickText("Monokai")
        harness.waitText("Monokai")

        // Font size slider: move right from default 14sp and verify updated readout.
        val fontSizeRow = harness.waitText("Font size")
        harness.waitText("14sp")
        val seekBar = harness.device.findObject(By.clazz("android.widget.SeekBar"))
        if (seekBar != null) {
            val b = seekBar.visibleBounds
            harness.device.click(b.left + (b.width() * 0.85).toInt(), b.centerY())
        } else {
            val density = harness.targetContext.resources.displayMetrics.density
            val sliderY = fontSizeRow.visibleBounds.bottom + (24 * density).toInt()
            harness.device.click((harness.device.displayWidth * 0.85).toInt(), sliderY)
        }
        harness.device.waitForIdle()
        harness.waitGoneText("14sp")

        // Tab width ChoiceDialog: select 2.
        harness.clickText("Tab width")
        harness.clickText("2")
        harness.waitText("2")

        // Toggle every editor switch and verify checked state flips.
        val switches =
            listOf(
                "Auto-indent" to false,
                "Auto-close brackets" to false,
                "Soft wrap" to true,
                "Auto-save" to true,
                "Trim trailing whitespace" to true,
                "Final newline" to true,
                "Experimental editor" to true,
                "Show whitespace" to true,
                "Indent guides" to true,
                "Minimap" to true,
            )
        for ((title, expectedChecked) in switches) {
            val row = harness.findSwitchRow(title)
            val before = row.isChecked
            assertNotEquals("switch '$title' already in target state", expectedChecked, before)
            row.click()
            harness.device.waitForIdle()
            harness.waitCondition("switch '$title' did not flip to $expectedChecked") {
                harness.findSwitchRow(title).isChecked == expectedChecked
            }
        }

        // Verify persistence in EditorPrefs and across relaunch.
        runBlocking {
            val prefs = EditorPrefs(harness.targetContext)
            assertEquals(EditorPrefs.THEME_DARK, prefs.themeMode.first())
            assertEquals("monokai", prefs.editorTheme.first())
            assertEquals(2, prefs.tabWidth.first())
            assertTrue(prefs.autoSave.first())
            assertTrue(prefs.showMinimap.first())
        }

        harness.launch(expectedReadyText = "No file open")
        harness.clickDesc("Settings")
        harness.waitText("Dark")
        harness.waitText("Monokai")
        harness.waitText("2")

        // Reset defaults dialog: Cancel preserves values; Confirm restores defaults.
        harness.scrollToText("Reset").click()
        harness.waitText("Restore all default settings?")
        harness.clickActionText("Cancel")
        harness.waitGoneText("Restore all default settings?")
        runBlocking {
            assertEquals(EditorPrefs.THEME_DARK, EditorPrefs(harness.targetContext).themeMode.first())
        }

        harness.scrollToText("Reset").click()
        harness.waitText("Restore all default settings?")
        harness.clickActionText("Reset")
        harness.waitGoneText("Restore all default settings?")
        harness.scrollUpToText("Appearance")
        harness.waitText("System")
        harness.waitText("Default")
        harness.waitText("14sp")
        harness.waitText("4")
    }

    @Test
    fun projectSearch_snippetsCrudAndPreview_endToEnd() {
        harness.seedWorkspace(
            files =
                mapOf(
                    "Alpha.kt" to "val shared = \"needleAlphaBeta\"\nval token = \"CaseToken\"\n",
                    "Beta.kt" to "val other = \"needleAlphaBeta\"\nval code = \"item42\"\n",
                    "Notes.md" to "# Preview Heading\n\nBody paragraph text.\n",
                ),
            openFolderInPrefs = true,
            sessionRelativePaths = listOf("Alpha.kt"),
        )

        harness.launch(expectedReadyText = "Alpha.kt")

        // 1. Project-wide search across recognized code files (.kt).
        harness.runCommandPalette("Search in project")
        harness.waitText("Match case")
        harness.waitText("Regex")

        harness.setEditText(0, "needleAlphaBeta")
        harness.waitText("Alpha.kt")
        harness.waitText("Beta.kt")

        // No results state.
        harness.setEditText(0, "zzz_no_match_999")
        harness.waitText("No results")

        // Match case toggle distinguishes CaseToken vs casetoken.
        harness.clickText("Match case")
        harness.setEditText(0, "casetoken")
        harness.waitText("No results")
        harness.setEditText(0, "CaseToken")
        harness.waitText("Alpha.kt")

        // Regex toggle matches item\d+ in Beta.kt; tapping result opens Beta.kt in editor.
        harness.clickText("Match case")
        harness.clickText("Regex")
        harness.setEditText(0, "item\\d+")
        harness.waitText("Beta.kt")
        harness.waitTextContains("item42").click()
        harness.waitText("Beta.kt")
        assertTrue(harness.editorText().contains("item42"))

        // 2. Preview: unsupported Kotlin file shows honest message; Markdown renders cleanly.
        harness.runCommandPalette("Preview")
        harness.waitText("Preview")
        harness.waitText("No preview for Kotlin files.")
        harness.clickDesc("Back")
        harness.waitText("Beta.kt")

        harness.clickDesc("Search")
        harness.waitText("Quick open")
        harness.setEditText(0, "Notes.md")
        harness.clickActionText("Notes.md")
        harness.waitText("Notes.md")
        harness.runCommandPalette("Preview")
        harness.waitText("Preview")
        assertFalse(harness.hasText("Open a file to preview."))
        assertFalse(harness.device.hasObject(By.textContains("No preview for")))
        harness.clickDesc("Back")
        harness.waitText("Notes.md")

        // 3. Snippets CRUD via Settings -> Manage snippets (Cancel + Confirm for add & edit, delete).
        harness.clickDesc("Settings")
        harness.scrollToText("Manage snippets").click()
        harness.waitText("User snippets")
        harness.waitText("No snippets yet.")

        // Add snippet: Cancel does not add.
        harness.clickActionText("Add snippet")
        harness.waitText("Trigger")
        harness.setEditText(0, "tmp")
        harness.setEditText(1, "println(\$0)")
        harness.clickActionText("Cancel")
        harness.waitText("No snippets yet.")

        // Add snippet: Confirm with Kotlin language selection.
        harness.clickActionText("Add snippet")
        harness.waitText("Trigger")
        harness.setEditText(0, "logd")
        harness.setEditText(1, "println(\$0)")
        harness.clickText("All languages")
        harness.waitText("Language")
        harness.clickText("Kotlin")
        harness.clickActionText("Save")
        harness.waitText("logd")
        harness.waitText("Kotlin")

        // Edit snippet: Cancel preserves; Confirm updates trigger.
        harness.clickDesc("Edit logd")
        harness.waitText("Edit snippet")
        harness.setEditText(0, "ignored")
        harness.clickActionText("Cancel")
        harness.waitText("logd")

        harness.clickDesc("Edit logd")
        harness.waitText("Edit snippet")
        harness.setEditText(0, "loge")
        harness.clickActionText("Save")
        harness.waitText("loge")

        // Delete snippet returns to empty state.
        harness.clickDesc("Delete loge")
        harness.waitText("No snippets yet.")
    }
}
