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
 * Code editor core E2E coverage:
 * - Typing, dirty indicator, Undo, Redo, Save to disk
 * - Find & Replace bar (query, match count, Next/Prev, Match case, Regex + invalid error,
 *   Replace, Replace All, Close)
 * - Tabs (multiple open tabs, switching, clean close, dirty close -> DiscardTabDialog
 *   Cancel & Confirm, ExitGuardDialog Cancel & Save all)
 * - Command Palette, Quick Open, Go To Line (Cancel & Confirm), Outline (Go to symbol),
 *   Problems diagnostics, Format document, Split view, Merge Resolver (Cancel & Apply),
 *   soft-wrap & line edit toolbar actions
 */
@RunWith(AndroidJUnit4::class)
class CodeEditorE2eTest {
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
    fun editor_typingUndoRedoAndSave_persistsToDisk() {
        val dir =
            harness.seedWorkspace(
                files = mapOf("Main.kt" to "val count = 1"),
                openFolderInPrefs = true,
                sessionRelativePaths = listOf("Main.kt"),
            )

        harness.launch(expectedReadyText = "Main.kt")
        assertFalse("Undo should start disabled", harness.waitButtonByDesc("Undo").isEnabled)
        assertFalse("Redo should start disabled", harness.waitButtonByDesc("Redo").isEnabled)
        assertFalse("Save should start disabled", harness.waitButtonByDesc("Save").isEnabled)

        // Edit text in CodeEditor -> dirty state enables Undo and Save.
        val editor = harness.editorField()
        editor.click()
        editor.text = "val count = 42"
        harness.device.waitForIdle()

        harness.waitCondition("Undo/Save should enable after edit") {
            harness.waitButtonByDesc("Undo").isEnabled && harness.waitButtonByDesc("Save").isEnabled
        }
        assertTrue(harness.editorText().contains("42"))

        // Undo reverts text and enables Redo.
        harness.clickDesc("Undo")
        harness.waitCondition("Undo should revert editor text") {
            harness.editorField().text == "val count = 1"
        }
        assertTrue("Redo should enable after Undo", harness.waitButtonByDesc("Redo").isEnabled)

        // Redo reapplies text.
        harness.clickDesc("Redo")
        harness.waitCondition("Redo should reapply editor text") {
            harness.editorField().text == "val count = 42"
        }

        // Explicit Save clears dirty indicator and writes bytes to disk.
        harness.clickDesc("Save")
        harness.waitCondition("Save button should disable after save") {
            !harness.waitButtonByDesc("Save").isEnabled
        }
        assertEquals("val count = 42", File(dir, "Main.kt").readText(Charsets.UTF_8))
    }

    @Test
    fun editor_findAndReplace_searchNavCaseRegexReplaceAndClose() {
        harness.seedWorkspace(
            files = mapOf("FindTarget.kt" to "foo Foo foo bar\nnum12 num34"),
            openFolderInPrefs = true,
            sessionRelativePaths = listOf("FindTarget.kt"),
        )

        harness.launch(expectedReadyText = "FindTarget.kt")
        harness.clickDesc("Find and replace")
        harness.waitText("0/0")
        harness.waitText("Match case")
        harness.waitText("Regex")

        // Case-insensitive search finds all 3 occurrences of "foo".
        harness.setEditText(0, "foo")
        harness.waitText("1/3")

        // Next / Previous match navigation updates the counter.
        harness.clickDesc("Next match")
        harness.waitText("2/3")
        harness.clickDesc("Previous match")
        harness.waitText("1/3")

        // Match case narrows to the 2 lowercase matches.
        harness.clickText("Match case")
        harness.waitText("1/2")

        // Single Replace replaces active match; Replace All replaces remaining lowercase match.
        harness.setEditText(1, "baz")
        harness.clickActionText("Replace")
        harness.waitText("1/1")
        harness.clickActionText("All")
        harness.waitText("0/0")
        val afterLiteral = harness.editorField().text.orEmpty()
        assertTrue("expected lowercase matches replaced, got '$afterLiteral'", afterLiteral.startsWith("baz Foo baz"))

        // Regex toggle: invalid pattern shows error; valid regex replaces both num tokens.
        harness.clickText("Regex")
        harness.setEditText(0, "[")
        harness.waitText("Invalid pattern")

        harness.setEditText(0, "num\\d+")
        harness.waitText("1/2")
        harness.setEditText(1, "NUM")
        harness.clickActionText("All")
        harness.waitText("0/0")
        val afterRegex = harness.editorField().text.orEmpty()
        assertTrue("expected regex replace all, got '$afterRegex'", afterRegex.contains("NUM NUM"))

        // Close find bar.
        harness.clickDesc("Close find bar")
        harness.waitGoneDesc("Close find bar")
    }

    @Test
    fun editor_tabsSwitchCloseCleanDirtyDiscardAndExitGuard() {
        val dir =
            harness.seedWorkspace(
                files =
                    mapOf(
                        "Alpha.kt" to "val a = 1",
                        "Beta.kt" to "val b = 2",
                    ),
                openFolderInPrefs = true,
                sessionRelativePaths = listOf("Alpha.kt", "Beta.kt"),
                activeRelativePath = "Alpha.kt",
            )

        harness.launch(expectedReadyText = "Alpha.kt")
        harness.waitDesc("Close Alpha.kt")
        harness.waitDesc("Close Beta.kt")
        assertTrue(harness.editorText().contains("val a = 1"))

        // Switch tab to Beta.kt and verify editor content updates.
        harness.clickText("Beta.kt")
        harness.waitCondition("switching tab should show Beta.kt content") {
            harness.editorText().contains("val b = 2")
        }

        // Close clean tab Alpha.kt directly (no confirmation dialog).
        harness.clickDesc("Close Alpha.kt")
        harness.waitGoneDesc("Close Alpha.kt")

        // Edit Beta.kt so it becomes dirty, then test DiscardTabDialog Cancel.
        val editor = harness.editorField()
        editor.click()
        editor.text = "val b = 200"
        harness.device.waitForIdle()
        harness.waitCondition("Save should enable on dirty Beta.kt") { harness.waitButtonByDesc("Save").isEnabled }

        harness.clickDesc("Close Beta.kt")
        harness.waitText("Discard unsaved changes?")
        harness.clickActionText("Cancel")
        harness.waitGoneText("Discard unsaved changes?")
        harness.waitDesc("Close Beta.kt")

        // Back press on dirty tab shows ExitGuardDialog; Cancel keeps editor open.
        harness.dismissImeIfShown()
        harness.device.pressBack()
        harness.waitText("Unsaved changes")
        harness.waitText("Save before leaving?")
        harness.clickActionText("Cancel")
        harness.waitGoneText("Unsaved changes")
        assertTrue(harness.editorText().contains("200"))

        // DiscardTabDialog Confirm closes the dirty tab without modifying disk bytes.
        harness.clickDesc("Close Beta.kt")
        harness.waitText("Discard unsaved changes?")
        harness.clickActionText("Discard")
        harness.waitText("No file open")
        assertEquals("val b = 2", File(dir, "Beta.kt").readText(Charsets.UTF_8))

        // Reopen Alpha.kt, make it dirty, and confirm ExitGuardDialog "Save all" persists to disk.
        harness.openDrawer()
        harness.clickText("Alpha.kt")
        val alphaField = harness.editorField()
        alphaField.click()
        alphaField.text = "val a = 999"
        harness.device.waitForIdle()
        harness.waitCondition("Save should enable on dirty Alpha.kt") { harness.waitButtonByDesc("Save").isEnabled }

        harness.dismissImeIfShown()
        harness.device.pressBack()
        harness.waitText("Unsaved changes")
        harness.clickActionText("Save all")
        harness.waitCondition("ExitGuardDialog Save all never persisted Alpha.kt") {
            File(dir, "Alpha.kt").readText(Charsets.UTF_8) == "val a = 999"
        }
    }

    @Test
    fun editor_paletteQuickOpenGoToLineOutlineProblemsFormatSplitAndMerge() {
        harness.seedWorkspace(
            files =
                mapOf(
                    "Symbols.kt" to "line1\nfun greetUser() {\n}\n",
                    "Broken.kt" to "fun oops() }\n",
                    "Data.json" to "{\"a\":1,\"b\":2}",
                    "Conflict.kt" to
                        "<<<<<<< HEAD\nval v = 1\n=======\nval v = 2\n>>>>>>> incoming\n",
                ),
            openFolderInPrefs = true,
            sessionRelativePaths = listOf("Symbols.kt", "Data.json"),
            activeRelativePath = "Symbols.kt",
        )

        harness.launch(expectedReadyText = "Symbols.kt")

        // Soft-wrap toggle and Indent toolbar action.
        harness.clickDesc("Wrap lines")
        harness.clickDesc("Wrap lines")

        // Command Palette: empty-match feedback, then open Go to line dialog.
        harness.openToolbarMenu()
        harness.clickActionText("Command palette")
        harness.waitText("Close")
        harness.setEditText(0, "zzz_no_command")
        harness.waitText("No results")
        harness.setEditText(0, "Go to line")
        harness.clickActionText("Go to line")

        // GoToLineDialog: Cancel then Confirm.
        harness.waitText("Go")
        harness.setEditText(0, "2")
        harness.clickActionText("Cancel")
        harness.waitGoneText("Go")

        harness.runCommandPalette("Go to line")
        harness.waitText("Go")
        harness.setEditText(0, "1")
        harness.clickActionText("Go")
        harness.waitGoneText("Go")

        // OutlineDialog (Go to symbol) lists Kotlin symbol greetUser.
        harness.runCommandPalette("Go to symbol")
        harness.waitText("Go to symbol")
        harness.waitText("greetUser")
        harness.clickActionText("greetUser")
        harness.waitGoneText("Go to symbol")

        // Split view with 2 open tabs, then close secondary pane.
        harness.runCommandPalette("Split view")
        harness.waitDesc("Close split view")
        harness.clickDesc("Close split view")
        harness.waitGoneDesc("Close split view")

        // Format document on minified Data.json pretty-prints it.
        harness.clickText("Data.json")
        harness.waitText("JSON")
        harness.runCommandPalette("Format document")
        harness.waitCondition("Format document should pretty-print JSON") {
            harness.editorText().contains("\n")
        }

        // Quick Open (top-bar Search icon) opens Broken.kt and triggers Problems diagnostics.
        harness.clickDesc("Search")
        harness.waitText("Quick open")
        harness.setEditText(0, "Broken")
        harness.clickActionText("Broken.kt")
        harness.waitText("Broken.kt")
        harness.waitDesc("Errors: 1, warnings: 0")
        harness.clickDesc("Errors: 1, warnings: 0")
        harness.waitText("Problems")
        harness.waitTextContains("Unmatched")
        harness.clickActionText("Close")
        harness.waitGoneText("Problems")

        // Quick Open Conflict.kt and test MergeResolverDialog Cancel & Apply (Theirs).
        harness.clickDesc("Search")
        harness.waitText("Quick open")
        harness.setEditText(0, "Conflict")
        harness.clickActionText("Conflict.kt")
        harness.waitText("Conflict.kt")

        harness.runCommandPalette("Resolve conflicts")
        harness.waitText("Resolve conflicts")
        harness.waitText("Current (ours)")
        harness.waitText("Incoming (theirs)")
        harness.clickActionText("Cancel")
        harness.waitGoneText("Resolve conflicts")
        assertTrue(harness.editorText().contains("<<<<<<<"))

        harness.runCommandPalette("Resolve conflicts")
        harness.waitText("Resolve conflicts")
        harness.clickActionText("Theirs")
        harness.clickActionText("Apply")
        harness.waitGoneText("Resolve conflicts")
        harness.waitCondition("MergeResolverDialog Apply should resolve conflict to Theirs") {
            val resolved = harness.editorField().text.orEmpty()
            !resolved.contains("<<<<<<<") && resolved.contains("val v = 2")
        }
    }
}
