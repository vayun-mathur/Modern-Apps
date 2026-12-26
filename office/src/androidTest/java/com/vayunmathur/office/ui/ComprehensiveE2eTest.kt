package com.vayunmathur.office.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.library.ui.odf.OdfContentBlock
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.office.data.OfficePrefs
import com.vayunmathur.office.data.odf.DocumentImporter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for Office home/recents, local file opening,
 * text editing & formatting, Insert/View menus & overlays, Find & Replace,
 * Undo/Redo, Save, and Unsaved Changes dialog flows.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest : OfficeE2eHarness() {
    @Test
    fun home_offlineEmptyStateAndTabSwitching() {
        clearOnlineState()
        resetPreferences()
        launch()
        // OfflineHome chrome and all creation/open CTAs render cleanly.
        waitText("Office")
        waitText("Open Document Format Viewer & Editor")
        waitText("Open Document")
        waitText("ODF, DOCX/XLSX/PPTX, CSV, Markdown & text")
        waitText("New Doc")
        waitText("New Sheet")
        waitText("New Slides")
        // Sibling tab switching: Offline -> Online -> Offline.
        clickText("Online")
        waitText("Online sharing is off")
        clickText("Offline")
        waitText("Open Document")
        assertInForeground()
    }

    @Test
    fun recents_emptyThenPopulated_viaDocumentOpen() {
        resetPreferences()
        assertTrue("expected empty recents before open", OfficePrefs.getRecentFiles(targetContext).isEmpty())
        val fixture =
            createTextFixture(
                "e2e_recent_notes.md",
                "# Meeting Summary\n\nAction items confirmed.",
            )
        try {
            launchWithFile(fixture, "text/markdown")
            waitTextContains("Meeting Summary")
            waitTextContains("Action items confirmed.")
            // Opening a local document records it in OfficePrefs (the sole recents store).
            waitUntil("recent entry persisted") {
                OfficePrefs.getRecentFiles(targetContext).any { it.second == fixture.name }
            }
            val persisted = OfficePrefs.getRecentFiles(targetContext)
            assertTrue("expected ${fixture.name} in recents: $persisted", persisted.any { it.second == fixture.name })
            assertInForeground()
        } finally {
            fixture.delete()
            OfficePrefs.clearRecentFiles(targetContext)
        }
    }

    @Test
    fun unsupportedLegacyDocument_showsErrorState() {
        val fixture = createTextFixture("e2e_legacy.doc", "unsupported legacy binary placeholder")
        try {
            launchWithFile(fixture, "application/msword")
            waitTextContains("Legacy .doc/.xls/.ppt files aren't supported.")
            waitText("Open Document")
            assertInForeground()
        } finally {
            fixture.delete()
            OfficePrefs.clearRecentFiles(targetContext)
        }
    }

    @Test
    fun newDoc_typeTextAndFormatControls() {
        launch()
        waitText("Open Document")
        clickText("New Doc")
        waitGoneText("Open Document")
        waitText("Untitled Document")

        // Type into ContinuousParagraphEditor (exposes EditText) so activeRunStart >= 0.
        setFieldAtRank(0, SEEDED_TEXT)
        waitTextContains(SEEDED_TEXT)

        val boldBtn = waitDesc("Bold")
        val barY = boldBtn.visibleBounds.centerY()

        // Paragraph style dropdown: Normal -> Heading 1 -> H1 -> Heading 2 -> H2.
        clickText("Normal")
        clickMenuItem("Heading 1")
        waitText("H1")
        clickText("H1")
        clickMenuItem("Heading 2")
        waitText("H2")

        // Inline format toggles.
        clickDesc("Bold")
        clickDesc("Italic")
        clickDesc("Underline")
        clickDesc("Strikethrough")

        // Text color picker dialog: open and select a swatch.
        clickObject(scrollRowToDesc(barY, "Text color"))
        waitText("Text Color")
        clickDesc("Red")
        waitGoneText("Text Color")

        // Alignment dropdown: Left -> Center -> icon updates to Align center.
        clickObject(scrollRowToDesc(barY, "Align left"))
        clickMenuItem("Center")
        waitDesc("Align center")

        // List toggles: bulleted, numbered, checkbox.
        clickObject(scrollRowToDesc(barY, "Bulleted list"))
        clickObject(scrollRowToDesc(barY, "Numbered list"))
        clickObject(scrollRowToDesc(barY, "Checkbox"))

        // Overflow formatting menu: Font size picker dialog.
        clickObject(scrollRowToDesc(barY, "More"))
        clickMenuItem("Font size…")
        waitText("Font Size")
        clickDesc("20 pt")
        waitGoneText("Font Size")

        // Table menu: Insert Table dialog Cancel then Confirm.
        val fieldsBeforeTable = findEditTextsSortedByTop().size
        clickObject(scrollRowToText(barY, "Table"))
        clickMenuItem("Insert Table")
        waitText("Insert Table")
        waitText("Rows")
        waitText("Columns")
        clickDialogAction("Cancel")
        waitGoneText("Insert Table")
        assertTrue(
            "Cancel should not insert table",
            findEditTextsSortedByTop().size == fieldsBeforeTable,
        )

        clickObject(scrollRowToText(barY, "Table"))
        clickMenuItem("Insert Table")
        waitText("Insert Table")
        clickDialogAction("Insert")
        waitGoneText("Insert Table")
        waitUntil("table cells rendered as EditTexts") {
            device.findObjects(By.clazz(EDIT_TEXT)).orEmpty().size > fieldsBeforeTable
        }
        assertInForeground()
    }

    @Test
    fun textEditor_insertAndViewMenus_dialogsAndOverlays() {
        resetPreferences()
        try {
            launch()
            waitText("Open Document")
            clickText("New Doc")
            waitGoneText("Open Document")
            setFieldAtRank(0, "Quarterly report overview")
            waitTextContains("Quarterly report overview")

            // Insert -> Special character…
            clickText("Insert")
            clickMenuItem("Special character…")
            waitText("Special Character")
            clickText("©")
            waitGoneText("Special Character")
            waitTextContains("©")

            // Insert -> Bookmark (Cancel then Add) + View -> Outline drawer.
            clickText("Insert")
            clickMenuItem("Bookmark")
            waitText("Add Bookmark")
            setFieldByLabel("Name", "TempMark")
            clickDialogAction("Cancel")
            waitGoneText("Add Bookmark")

            clickText("Insert")
            clickMenuItem("Bookmark")
            waitText("Add Bookmark")
            setFieldByLabel("Name", "Intro")
            clickDialogAction("Add")
            waitGoneText("Add Bookmark")

            clickText("View")
            clickMenuItem("Outline")
            waitText("Outline")
            waitText("Bookmarks")
            waitTextContains("Intro")
            clickText("🔖 Intro")
            waitGoneText("Bookmarks")

            // Insert -> Comment… -> View -> Comments… -> Resolve -> Empty state.
            clickText("Insert")
            clickMenuItem("Comment…")
            waitText("Insert Comment")
            setFieldByLabel("Author", "Reviewer")
            setFieldByLabel("Comment", "Verify totals")
            clickDialogAction("Insert")
            waitGoneText("Insert Comment")

            clickText("View")
            clickMenuItem("Comments…")
            waitText("Comments (1)")
            waitTextContains("Reviewer")
            waitText("Verify totals")
            clickDialogAction("Resolve")
            waitText("Comments (0)")
            waitText("No comments yet.")
            clickDialogAction("Close")
            waitGoneText("Comments (0)")

            // Insert -> Footnote… (Cancel then Insert).
            clickText("Insert")
            clickMenuItem("Footnote…")
            waitText("Insert Footnote")
            clickDialogAction("Cancel")
            waitGoneText("Insert Footnote")

            clickText("Insert")
            clickMenuItem("Footnote…")
            waitText("Insert Footnote")
            setFieldByLabel("Footnote text", "Source appendix")
            clickDialogAction("Insert")
            waitGoneText("Insert Footnote")
            waitTextContains("Source appendix")

            // Insert -> Header & footer… -> Save -> Header renders in document.
            clickText("Insert")
            clickMenuItem("Header & footer…")
            waitText("Header & Footer")
            setFieldByLabel("Header", "Doc Header")
            setFieldByLabel("Footer", "Doc Footer")
            clickDialogAction("Save")
            waitGoneText("Header & Footer")
            waitText("Doc Header")

            // View -> Zoom text (font scale bar) toggle on/off.
            clickText("View")
            clickMenuItem("Zoom text")
            waitText("Reset")
            clickText("Reset")
            clickText("View")
            clickMenuItem("Zoom text")
            waitGoneText("Reset")

            // View -> Word count bar toggle on/off.
            clickText("View")
            clickMenuItem("Word count bar")
            waitTextContains("words ·")
            waitTextContains("min read")
            clickText("View")
            clickMenuItem("✓ Word count bar")
            waitGoneTextContains("min read")

            // View -> Night reading mode & Document dark mode checkmarks.
            clickText("View")
            clickMenuItem("Night reading mode")
            clickText("View")
            waitText("✓ Night reading mode")
            clickMenuItem("✓ Night reading mode")

            clickText("View")
            clickMenuItem("Document dark mode")
            clickText("View")
            waitText("✓ Document dark mode")
            clickMenuItem("✓ Document dark mode")

            // View -> Track changes… empty state.
            clickText("View")
            clickMenuItem("Track changes…")
            waitText("Tracked changes (0)")
            waitText("No tracked changes.")
            clickDialogAction("Close")
            waitGoneText("Tracked changes (0)")

            // View -> Page setup… apply Letter / Landscape / Wide and verify persisted in doc.
            clickText("View")
            clickMenuItem("Page setup…")
            waitText("Page setup")
            clickText("Letter")
            clickText("Landscape")
            clickText("Wide")
            clickDialogAction("Apply")
            waitGoneText("Page setup")

            clickText("View")
            clickMenuItem("Page setup…")
            waitText("● Letter")
            waitText("● Landscape")
            waitText("● Wide")
            clickDialogAction("Cancel")
            waitGoneText("Page setup")
            assertInForeground()
        } finally {
            resetPreferences()
        }
    }

    @Test
    fun findAndReplace_navigationMatchOptionsAndReplacements() {
        val fixture =
            createTextFixture(
                "e2e_find_replace.txt",
                "apple first line\nApple mixed line\napplesauce third line",
            )
        try {
            launchWithFile(fixture, "text/plain")
            waitTextContains("apple first line")

            // Open Find bar from top-bar Search action.
            clickDesc("Search")
            waitText("Search")

            // Search "apple": case-insensitive, whole-word off matches all 3 paragraphs.
            setFieldAtRank(0, "apple")
            waitText("1/3")
            clickText("Next ▶")
            waitText("2/3")
            clickText("◀ Prev")
            waitText("1/3")

            // Expand Replace bar and verify match-case & whole-word filters.
            clickText("Replace")
            waitText("One")
            waitText("All")
            waitText("☐ Case")
            waitText("☐ Word")

            clickText("☐ Case")
            waitText("☑ Case")
            waitText("1/2")

            clickText("☐ Word")
            waitText("☑ Word")
            waitText("1/1")

            // Turn filters back off -> back to 1/3.
            clickText("☑ Word")
            waitText("☐ Word")
            clickText("☑ Case")
            waitText("☐ Case")
            waitText("1/3")

            // Replace one occurrence, then replace all remaining occurrences.
            setFieldAtRank(1, "orange")
            clickText("One")
            waitText("1/2")
            waitTextContains("orange first line")

            clickText("All")
            waitTextContains("orange mixed line")
            waitTextContains("orangesauce third line")
            assertNull("apple should be fully replaced", device.findObject(By.textContains("apple")))

            // Close Find bar.
            clickDesc("Close")
            waitGoneText("Replace")
            assertInForeground()
        } finally {
            fixture.delete()
            OfficePrefs.clearRecentFiles(targetContext)
        }
    }

    @Test
    fun undoRedo_andUnsavedChangesDialog_cancelAndDiscard() {
        launch()
        waitText("Open Document")
        clickText("New Doc")
        waitGoneText("Open Document")

        // Fresh new document starts with Undo & Redo disabled.
        assertFalse("Undo should start disabled", isControlEnabled(waitDesc("Undo")))
        assertFalse("Redo should start disabled", isControlEnabled(waitDesc("Redo")))

        // Edit text -> Undo enables; Undo reverts & enables Redo; Redo restores.
        setFieldAtRank(0, UNDO_SAMPLE_TEXT)
        waitTextContains(UNDO_SAMPLE_TEXT)
        waitUntil("Undo enabled after edit") { isControlEnabled(waitDesc("Undo")) }

        clickDesc("Undo")
        waitUntil("Undo cleared typed text") {
            device.findObject(By.textContains(UNDO_SAMPLE_TEXT)) == null
        }
        waitUntil("Redo enabled after Undo") { isControlEnabled(waitDesc("Redo")) }

        clickDesc("Redo")
        waitTextContains(UNDO_SAMPLE_TEXT)

        // Back -> Unsaved Changes dialog -> Cancel keeps editor open.
        clickDesc("Back")
        waitText("Unsaved Changes")
        waitText("Save changes before leaving?")
        clickDialogAction("Cancel")
        waitGoneText("Unsaved Changes")
        waitTextContains(UNDO_SAMPLE_TEXT)

        // Back -> Unsaved Changes dialog -> Discard returns to OfflineHome.
        clickDesc("Back")
        waitText("Unsaved Changes")
        clickDialogAction("Discard")
        waitText("Open Document")
        assertInForeground()
    }

    @Test
    fun saveWritableLocalDocument_persistsAndClearsUnsaved() {
        val fixture =
            createOdtFixture(
                fileName = "e2e_writable.odt",
                title = "Writable Sample",
                lines = listOf("Initial paragraph"),
            )
        try {
            launchWithFile(fixture, "application/vnd.oasis.opendocument.text")
            waitTextContains("Initial paragraph")
            assertFalse("Save should start disabled on unmodified file", isControlEnabled(waitDesc("Save")))

            setFieldAtRank(0, "Updated persisted paragraph")
            waitTextContains("Updated persisted paragraph")
            waitUntil("Save enabled after edit") { isControlEnabled(waitDesc("Save")) }

            clickDesc("Save")
            waitUntil("Save disabled once write finishes") { !isControlEnabled(waitDesc("Save")) }

            // Re-parse the ODT file on disk to prove the edit was saved atomically.
            val reloaded =
                DocumentImporter.open(targetContext, Uri.fromFile(fixture), fixture.name)
                    as OdfDocument.TextDocument
            val plain =
                reloaded.content
                    .mapNotNull { block ->
                        val para = (block as? OdfContentBlock.Paragraph)?.paragraph
                        para?.spans?.joinToString("") { s -> s.text }
                    }.joinToString("\n")
            assertNotNull(reloaded)
            assertTrue("saved file missing edited text: $plain", plain.contains("Updated persisted paragraph"))

            // Leaving a saved document does not show the Unsaved Changes dialog.
            clickDesc("Back")
            assertNull(
                "unsaved dialog should not show after save",
                device.wait(Until.findObject(By.text("Unsaved Changes")), 2_000L),
            )
        } finally {
            fixture.delete()
            OfficePrefs.clearRecentFiles(targetContext)
        }
    }

    private companion object {
        const val SEEDED_TEXT = "E2E office text"
        const val UNDO_SAMPLE_TEXT = "Undoable sentence"
    }
}
