package com.vayunmathur.office.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.office.data.OfficePrefs
import com.vayunmathur.office.platform.OfficeDocMeta
import com.vayunmathur.office.platform.OfficeRoles
import com.vayunmathur.office.sync.OfficeSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for spreadsheets (cell/formula editing, rows/cols, freeze, sort,
 * sheet add/rename Cancel & Confirm/delete, cell formatting), presentations
 * (element editing, add/dup/reorder/delete slides, undo/redo, Go to Slide Cancel
 * & Confirm, Slideshow, timer, speaker notes, background, transition), export &
 * share triggers across all document types, OnlineHome (disabled, enabled-empty,
 * populated with join-request Deny and owner/member Delete dialogs Cancel &
 * Confirm, plus Share online dialog), and Settings dialog (Cancel, Save,
 * persistence).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest : OfficeE2eHarness() {
    @Test
    fun newSheetAndNewSlides_editorSurfacesDiffer() {
        launch()
        waitText("Open Document")
        clickText("New Sheet")
        waitGoneText("Open Document")
        waitText("Untitled Spreadsheet")
        waitText("Sheet 1")
        assertNull("presentation surface leaked into spreadsheet editor", device.findObject(By.text("Slide 1 of 1")))

        launch()
        waitText("Open Document")
        clickText("New Slides")
        waitGoneText("Open Document")
        waitText("Untitled Presentation")
        waitText("Slide 1 of 1")
        assertNull("spreadsheet surface leaked into presentation editor", device.findObject(By.text("Sheet 1")))
        assertInForeground()
    }

    @Test
    fun spreadsheet_cellEditFormulaRowsColsFreezeSortAndFormat() {
        val fixture =
            createTextFixture(
                "e2e_budget.csv",
                "Alpha,10\nBeta,20\nGamma,5",
            )
        try {
            launchWithFile(fixture, "text/csv")
            waitText("Alpha")
            waitText("20")

            val toolbarY = waitText("+ Row").visibleBounds.centerY()
            val bottomBarY = waitDesc("Bold").visibleBounds.centerY()

            // Tap cell A1 ("Alpha") -> edit bar opens with "A1" & "Done"; edit to "Delta".
            clickObject(waitText("Alpha"))
            waitText("A1")
            waitText("Done")
            setFieldByCurrentText("Alpha", "Delta")
            clickText("Done")
            waitText("Delta")

            // Tap cell B3 ("5") -> enter formula "=B1+B2" -> evaluates to "30".
            clickObject(waitText("5"))
            waitText("B3")
            setFieldByCurrentText("5", "=B1+B2")
            clickText("Done")
            waitText("30")

            // Add row and add column ("C" column header appears).
            clickObject(scrollRowToText(toolbarY, "+ Row"))
            waitText("4")
            clickObject(scrollRowToText(toolbarY, "+ Col"))
            waitText("C")

            // Freeze / Unfreeze toggle.
            clickObject(scrollRowToText(toolbarY, "Freeze"))
            waitText("Unfreeze")
            clickObject(scrollRowToText(toolbarY, "Unfreeze"))
            waitText("Freeze")

            // Sort dialog: toggle A->Z / Z->A, Cancel, then reopen and confirm Sort.
            clickObject(scrollRowToText(toolbarY, "Sort"))
            waitText("Sort Rows")
            clickText("A→Z ↑")
            waitText("Z→A ↓")
            clickDialogAction("Cancel")
            waitGoneText("Sort Rows")

            clickObject(scrollRowToText(toolbarY, "Sort"))
            waitText("Sort Rows")
            clickDialogAction("Sort")
            waitGoneText("Sort Rows")

            // Select cell "Delta" -> exercise cell formatting & cell overlays.
            clickObject(waitText("Delta"))
            waitText("Done")
            clickDesc("Bold")
            clickDesc("Italic")

            clickObject(scrollRowToText(bottomBarY, "Fill"))
            waitText("Background Color")
            clickDialogAction("Cancel")
            waitGoneText("Background Color")

            // Cell comment dialog: Cancel then Save.
            clickObject(scrollRowToDesc(bottomBarY, "More"))
            clickMenuItem("Comment…")
            waitText("Cell comment")
            clickDialogAction("Cancel")
            waitGoneText("Cell comment")

            clickObject(scrollRowToDesc(bottomBarY, "More"))
            clickMenuItem("Comment…")
            waitText("Cell comment")
            setFieldByLabel("Comment", "Q4 baseline")
            clickDialogAction("Save")
            waitGoneText("Cell comment")

            // Row/column size dialog: Cancel then Apply.
            clickObject(scrollRowToDesc(bottomBarY, "More"))
            clickMenuItem("Row/column size…")
            waitText("Row / column size")
            clickDialogAction("Cancel")
            waitGoneText("Row / column size")

            clickObject(scrollRowToDesc(bottomBarY, "More"))
            clickMenuItem("Row/column size…")
            waitText("Row / column size")
            setFieldByLabel("Column width (px)", "120")
            clickDialogAction("Apply")
            waitGoneText("Row / column size")

            // Number format submenu.
            clickObject(scrollRowToDesc(bottomBarY, "More"))
            clickMenuItem("Number format")
            clickMenuItem("Currency ($)")

            // Bottom bar Add menu -> Chart… dialog (Cancel).
            clickObject(scrollRowToDesc(bottomBarY, "Add"))
            clickMenuItem("Chart…")
            waitText("Insert Chart")
            clickDialogAction("Cancel")
            waitGoneText("Insert Chart")
            assertInForeground()
        } finally {
            fixture.delete()
            OfficePrefs.clearRecentFiles(targetContext)
        }
    }

    @Test
    fun spreadsheet_addRenameCancelConfirmAndDeleteSheet() {
        launch()
        waitText("Open Document")
        clickText("New Sheet")
        waitGoneText("Open Document")
        waitText("Sheet 1")

        // Add second sheet -> "Sheet 2" tab and "- Sheet" action appear.
        clickDesc("Add sheet")
        waitText("Sheet 2")
        val toolbarY = waitText("+ Row").visibleBounds.centerY()
        scrollRowToText(toolbarY, "- Sheet")

        // Tap "Sheet 2" text directly to open Rename Sheet dialog -> Cancel keeps "Sheet 2".
        clickObject(waitText("Sheet 2"))
        waitText("Rename Sheet")
        setFieldByCurrentText("Sheet 2", "TempName")
        clickDialogAction("Cancel")
        waitGoneText("Rename Sheet")
        waitText("Sheet 2")
        assertNull("cancelled sheet rename applied", device.findObject(By.text("TempName")))

        // Reopen Rename Sheet -> Confirm ("OK") renames tab to "Budget".
        clickObject(waitText("Sheet 2"))
        waitText("Rename Sheet")
        setFieldByCurrentText("Sheet 2", "Budget")
        clickDialogAction("OK")
        waitGoneText("Rename Sheet")
        waitText("Budget")

        // Delete active sheet -> "Budget" and "- Sheet" disappear.
        clickObject(scrollRowToText(toolbarY, "- Sheet"))
        waitGoneText("Budget")
        assertNull("- Sheet should hide with one sheet left", device.findObject(By.text("- Sheet")))
        assertInForeground()
    }

    @Test
    fun presentation_editSlidesReorderUndoRedoAndDialogs() {
        launch()
        waitText("Open Document")
        clickText("New Slides")
        waitGoneText("Open Document")
        waitText("Slide 1 of 1")
        waitText("Title")

        val slideBarY = waitText("+ Slide").visibleBounds.centerY()
        val bottomBarY = waitDesc("Bold").visibleBounds.centerY()

        // Tap "Title" frame -> edit text, then add a new text box.
        clickObject(waitText("Title"))
        setFieldByCurrentText("Title", "Quarterly Review")
        waitTextContains("Quarterly Review")

        clickObject(scrollRowToText(slideBarY, "+ Text"))
        waitText("New text")

        // Add slide -> Slide 1 of 2; verify Undo -> 1 of 1 and Redo -> 1 of 2.
        clickObject(scrollRowToText(slideBarY, "+ Slide"))
        waitText("Slide 1 of 2")
        clickDesc("Undo")
        waitText("Slide 1 of 1")
        clickDesc("Redo")
        waitText("Slide 1 of 2")

        // Duplicate slide -> 3 slides; navigate Next / Prev and reorder Down / Up.
        clickObject(scrollRowToText(slideBarY, "Dup"))
        waitText("Slide 1 of 3")
        clickText("Next ▶")
        waitText("Slide 2 of 3")
        clickText("◀ Prev")
        waitText("Slide 1 of 3")

        clickObject(scrollRowToDesc(slideBarY, "Move slide down"))
        waitText("Slide 2 of 3")
        clickObject(scrollRowToDesc(slideBarY, "Move slide up"))
        waitText("Slide 1 of 3")

        // Go to Slide dialog: Cancel keeps Slide 1 of 3; Confirm jumps to Slide 2 of 3.
        clickText("Slide 1 of 3")
        waitText("Go to Slide")
        waitText("Slide number (1-3)")
        setFieldByLabel("Slide number (1-3)", "2")
        clickDialogAction("Cancel")
        waitGoneText("Go to Slide")
        waitText("Slide 1 of 3")

        clickText("Slide 1 of 3")
        waitText("Go to Slide")
        setFieldByLabel("Slide number (1-3)", "2")
        clickDialogAction("Go")
        waitGoneText("Go to Slide")
        waitText("Slide 2 of 3")

        // Slideshow dialog: Play opens at 2 / 3 -> Next advances to 3 / 3 -> Close returns on Slide 3 of 3.
        clickText("Play")
        waitText("2 / 3")
        waitText("Close")
        clickDesc("Next ▶")
        waitText("3 / 3")
        clickDialogAction("Close")
        waitGoneText("3 / 3")
        waitText("Slide 3 of 3")

        // Presentation timer from View menu.
        clickText("View")
        clickMenuItem("Presentation timer")
        waitTextContains("⏱ 00:")
        waitText("Reset")
        clickText("Reset")
        clickText("Stop")
        waitGoneTextContains("⏱ 00:")

        // Select slide element ("New Slide") -> Speaker notes, Slide background, Slide transition.
        clickObject(waitText("New Slide"))
        clickObject(scrollRowToDesc(bottomBarY, "More"))
        clickMenuItem("Speaker notes…")
        waitText("Speaker notes")
        setFieldByLabel("Notes for this slide", "Presenter talking points")
        clickDialogAction("Save")
        waitGoneText("Notes for this slide")

        clickObject(scrollVerticallyToText("Speaker notes"))
        waitText("Presenter talking points")
        waitText("Hide Notes")
        clickText("Hide Notes")

        clickObject(scrollRowToDesc(bottomBarY, "More"))
        clickMenuItem("Slide background…")
        waitText("Slide background")
        clickDialogAction("Cancel")
        waitGoneText("Slide background")

        clickObject(scrollRowToDesc(bottomBarY, "More"))
        clickMenuItem("Slide transition…")
        waitText("Slide transition")
        clickText("None")
        clickMenuItem("Fade")
        clickDialogAction("Apply")
        waitGoneText("Slide transition")

        // Delete slide reduces total from 3 to 2.
        clickObject(scrollRowToText(slideBarY, "Delete"))
        waitText("Slide 2 of 2")
        assertInForeground()
    }

    @Test
    fun exportAndShareTriggers_allDocTypes() {
        clearOnlineState()
        val odtFixture =
            createOdtFixture(
                fileName = "e2e_export_sample.odt",
                title = "Export Sample",
                lines = listOf("Exportable text body"),
            )
        try {
            // 1. Text doc (opened from local file -> File menu also exposes "Share").
            launchWithFile(odtFixture, "application/vnd.oasis.opendocument.text")
            waitTextContains("Exportable text body")

            clickText("File")
            waitText("Save")
            waitText("Save As…")
            waitText("Share online…")
            waitText("Print")
            waitText("Share")
            waitText("Settings")
            clickMenuItem("Export ▸")
            waitText("Export as Text")
            waitText("Flat ODF…")
            waitText("Word (.docx)…")
            waitText("PDF (.pdf)…")
            clickMenuItem("Word (.docx)…")
            waitText("Export to non-ODF format")
            waitText("Some formatting may be lost outside ODF.")
            clickDialogAction("Cancel")
            waitGoneText("Export to non-ODF format")

            // File -> Share online… when offline-disabled prompts Enable online sharing? -> Cancel.
            clickText("File")
            clickMenuItem("Share online…")
            waitText("Enable online sharing?")
            waitText("Generates encryption keys and registers this device.")
            clickDialogAction("Cancel")
            waitGoneText("Enable online sharing?")

            // 2. Spreadsheet export menu & non-ODF warning dialog.
            launch()
            waitText("Open Document")
            clickText("New Sheet")
            waitGoneText("Open Document")
            clickText("File")
            clickMenuItem("Export ▸")
            waitText("Excel (.xlsx)…")
            waitText("CSV…")
            waitText("TSV…")
            clickMenuItem("CSV…")
            waitText("Export to non-ODF format")
            clickDialogAction("Cancel")
            waitGoneText("Export to non-ODF format")

            // 3. Presentation export menu & non-ODF warning dialog.
            launch()
            waitText("Open Document")
            clickText("New Slides")
            waitGoneText("Open Document")
            clickText("File")
            clickMenuItem("Export ▸")
            waitText("PowerPoint (.pptx)…")
            clickMenuItem("PowerPoint (.pptx)…")
            waitText("Export to non-ODF format")
            clickDialogAction("Cancel")
            waitGoneText("Export to non-ODF format")
            assertInForeground()
        } finally {
            odtFixture.delete()
            OfficePrefs.clearRecentFiles(targetContext)
            clearOnlineState()
        }
    }

    @Test
    fun onlineHome_disabledAndEnabledEmptyStates() {
        clearOnlineState()
        try {
            // Disabled state: honest off notice, enable button, no delete affordance.
            launch()
            waitText("Open Document")
            clickText("Online")
            waitText("Online sharing is off")
            waitText("Enable online sharing")
            assertNull(
                "delete affordance present while online sharing is off",
                device.wait(Until.findObject(By.desc("Delete")), 2_000L),
            )

            // Enabled but empty state: device ID header + Copy + empty notice.
            seedOnlineState(docs = emptyList())
            launch()
            waitText("Open Document")
            clickText("Online")
            waitText("Your device ID")
            waitText("Copy")
            waitText("No online documents yet.")
            assertNull(
                "delete affordance present with empty online doc list",
                device.wait(Until.findObject(By.desc("Delete")), 2_000L),
            )
            assertInForeground()
        } finally {
            clearOnlineState()
        }
    }

    @Test
    fun onlineHome_populatedDeleteDialogsCancelConfirm_andShareDialog() {
        val ownerDoc =
            OfficeDocMeta(
                docId = "e2e-doc-owner-1",
                title = "E2E Owner Plan",
                keyB64 = DETERMINISTIC_DOC_KEY_B64,
                owner = true,
                charMode = true,
                role = OfficeRoles.OWNER,
            )
        val sharedDoc =
            OfficeDocMeta(
                docId = "e2e-doc-shared-2",
                title = "E2E Shared Notes",
                keyB64 = DETERMINISTIC_DOC_KEY_B64,
                owner = false,
                charMode = true,
                role = OfficeRoles.EDITOR,
            )
        val joinRequest =
            OfficeSync.JoinRequest(
                docId = ownerDoc.docId,
                requesterId = "e2e-peer-0002",
                name = "Alex",
            )
        seedOnlineState(docs = listOf(ownerDoc, sharedDoc), requests = listOf(joinRequest))
        try {
            launch()
            waitText("Open Document")
            clickText("Online")

            // Join request row renders with Approve & Deny; Deny removes it locally.
            waitText("Requests")
            waitTextContains("Alex wants to join")
            waitText("Approve")
            clickText("Deny")
            waitGoneText("Requests")

            // Populated online document rows render with owner vs shared labels.
            waitText("E2E Owner Plan")
            waitText("Shared by you")
            waitText("E2E Shared Notes")
            waitText("Shared with you")

            // Owner Delete dialog: Cancel keeps doc; Confirm deletes it.
            clickDeleteIconForRow("E2E Owner Plan")
            waitText("Delete document")
            waitTextContains("E2E Owner Plan")
            clickDialogAction("Cancel")
            waitGoneText("Delete document")
            waitText("E2E Owner Plan")

            clickDeleteIconForRow("E2E Owner Plan")
            waitText("Delete document")
            clickDialogAction("Delete document")
            waitGoneText("E2E Owner Plan")

            // Non-owner Remove dialog: Cancel keeps doc; Confirm removes it -> empty list.
            clickDeleteIconForRow("E2E Shared Notes")
            waitText("Remove")
            waitTextContains("E2E Shared Notes")
            clickDialogAction("Cancel")
            waitGoneText("Remove")
            waitText("E2E Shared Notes")

            clickDeleteIconForRow("E2E Shared Notes")
            waitText("Remove")
            clickDialogAction("Remove")
            waitGoneText("E2E Shared Notes")
            waitText("No online documents yet.")

            // Share online dialog when enabled: opens from File -> Share online…, allows role switch & Close.
            clickText("Offline")
            waitText("Open Document")
            clickText("New Doc")
            waitGoneText("Open Document")
            clickText("File")
            clickMenuItem("Share online…")
            waitText("Share online")
            waitText("Document name")
            waitText("Recipient device ID")
            waitText("editor")
            clickText("editor")
            clickMenuItem("viewer")
            waitText("viewer")
            clickDialogAction("Close")
            waitGoneText("Share online")
            assertInForeground()
        } finally {
            clearOnlineState()
        }
    }

    @Test
    fun settingsDialog_cancelSaveAndPersistence() {
        resetPreferences()
        try {
            launch()
            waitText("Open Document")
            clickText("New Doc")
            waitGoneText("Open Document")

            // Open Settings -> verify defaults, toggle Auto-save off, Cancel preserves defaults.
            clickText("File")
            clickMenuItem("Settings")
            waitText("Settings")
            waitText("Auto-save")
            waitText("ON")
            waitText("Interval (seconds)")
            waitText("Default Font Size: 16pt")
            waitText("Document theme")
            waitText("Unchanged")
            waitText("Follow system theme")

            clickText("ON")
            waitText("Off")
            waitGoneText("Interval (seconds)")
            clickDialogAction("Cancel")
            waitGoneText("Settings")
            assertTrue("Cancel should preserve auto-save enabled", OfficePrefs.isAutoSaveEnabled(targetContext))
            assertEquals(60, OfficePrefs.autoSaveIntervalSeconds(targetContext))

            // Reopen Settings -> change theme & interval -> Save -> verify persisted in OfficePrefs.
            clickText("File")
            clickMenuItem("Settings")
            waitText("Settings")
            clickText("Follow system theme")
            setFieldByLabel("Interval (seconds)", "45")
            clickDialogAction("Save")
            waitGoneText("Settings")

            assertEquals(45, OfficePrefs.autoSaveIntervalSeconds(targetContext))
            assertEquals("FOLLOW_SYSTEM", OfficePrefs.rawDocumentThemeMode(targetContext))

            // Reopen Settings -> persisted interval visible; disable Auto-save -> Save -> persists.
            clickText("File")
            clickMenuItem("Settings")
            waitText("Settings")
            waitText("45")
            clickText("ON")
            waitText("Off")
            clickDialogAction("Save")
            waitGoneText("Settings")

            assertFalse("auto-save disable did not persist", OfficePrefs.isAutoSaveEnabled(targetContext))
            clickText("File")
            clickMenuItem("Settings")
            waitText("Off")
            clickDialogAction("Cancel")
            waitGoneText("Settings")
            assertInForeground()
        } finally {
            resetPreferences()
        }
    }
}
