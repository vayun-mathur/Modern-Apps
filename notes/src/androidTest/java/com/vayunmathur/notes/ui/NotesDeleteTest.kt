package com.vayunmathur.notes.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end journeys for #1027 DeleteNoteDialog:
 * - Editor delete: Cancel keeps the note intact; Confirm deletes it and pops to list.
 * - Multi-select list delete (single & multiple): Cancel keeps notes intact; Confirm deletes all selected.
 */
@RunWith(AndroidJUnit4::class)
class NotesDeleteTest {
    @Test
    fun deleteNote_multiSelect_cancelKeeps_confirmDeletes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val device = NotesE2eHarness.launchList(instrumentation)
        NotesE2eHarness.createNote(device, packageName, MULTI_NOTE_ONE, "$MULTI_NOTE_ONE body text")
        NotesE2eHarness.createNote(device, packageName, MULTI_NOTE_TWO, "$MULTI_NOTE_TWO body text")

        // Single multi-select: Cancel in DeleteNoteDialog keeps the note intact.
        val row1 = NotesE2eHarness.waitText(device, MULTI_NOTE_ONE, "first note is not listed")
        row1.longClick()
        NotesE2eHarness.clickSafe(
            device,
            By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION)),
            "multi-select delete never appeared",
        )

        NotesE2eHarness.waitText(device, DELETE_CONFIRM_TITLE, "delete confirmation dialog never appeared")
        NotesE2eHarness.waitText(
            device,
            "\"$MULTI_NOTE_ONE\" will be permanently deleted.",
            "named delete confirmation message missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.clickSafe(
            device,
            By.text(CANCEL_LABEL),
            "delete cancel button never appeared",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        assertTrue(
            "cancelled note must remain listed",
            NotesE2eHarness.pollUntil { device.findObject(By.text(MULTI_NOTE_ONE)) != null },
        )

        // Select second note too -> multi-delete dialog says "Delete 2 notes?" -> Confirm deletes both.
        NotesE2eHarness.clickSafe(device, By.text(MULTI_NOTE_TWO), "second note is not listed")
        NotesE2eHarness.waitText(
            device,
            "2",
            "selection count should show 2",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.clickSafe(
            device,
            By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION)),
            "multi-select delete button missing for 2 notes",
        )

        NotesE2eHarness.waitText(device, "Delete 2 notes?", "plural delete confirmation title missing")
        NotesE2eHarness.waitText(
            device,
            "These 2 notes will be permanently deleted.",
            "plural delete confirmation message missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.clickSafe(device, By.text(DELETE_DESCRIPTION), "delete confirm button never appeared")

        assertTrue(
            "first deleted note is still listed",
            NotesE2eHarness.pollUntil { device.findObject(By.text(MULTI_NOTE_ONE)) == null },
        )
        assertTrue(
            "second deleted note is still listed",
            NotesE2eHarness.pollUntil { device.findObject(By.text(MULTI_NOTE_TWO)) == null },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun deleteNote_fromEditor_cancelKeeps_confirmDeletes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val device = NotesE2eHarness.launchList(instrumentation)
        NotesE2eHarness.createNote(device, packageName, EDITOR_DELETE_TITLE, EDITOR_DELETE_BODY)

        // Open the note in editor and tap top-bar Delete -> Cancel must keep us in editor and keep note.
        NotesE2eHarness.clickSafe(device, By.text(EDITOR_DELETE_TITLE), "saved note missing")
        NotesE2eHarness.waitText(device, EDITOR_DELETE_TITLE, "editor did not reopen saved note")
        NotesE2eHarness.clickSafe(
            device,
            By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION)),
            "editor Delete button never appeared",
        )

        NotesE2eHarness.waitText(device, DELETE_CONFIRM_TITLE, "editor DeleteNoteDialog never appeared")
        NotesE2eHarness.waitText(
            device,
            "\"$EDITOR_DELETE_TITLE\" will be permanently deleted.",
            "editor delete dialog must name the note",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        NotesE2eHarness.clickSafe(
            device,
            By.text(CANCEL_LABEL),
            "editor delete cancel button missing",
            NotesE2eHarness.SHORT_TIMEOUT_MS,
        )
        assertTrue(
            "dialog should dismiss after Cancel",
            NotesE2eHarness.pollUntil(NotesE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(DELETE_CONFIRM_TITLE)) == null
            },
        )

        // Back out to list and verify the note is still intact.
        NotesE2eHarness.navigateBackToList(device, packageName)
        NotesE2eHarness.waitText(
            device,
            EDITOR_DELETE_TITLE,
            "note vanished even though delete was cancelled",
        )

        // Reopen and confirm delete -> note disappears and editor pops back to list.
        NotesE2eHarness.clickSafe(device, By.text(EDITOR_DELETE_TITLE), "saved note missing on reopen")
        NotesE2eHarness.waitText(device, EDITOR_DELETE_TITLE, "editor did not reopen saved note")
        NotesE2eHarness.clickSafe(
            device,
            By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION)),
            "editor Delete button missing on reopen",
        )
        NotesE2eHarness.waitText(device, DELETE_CONFIRM_TITLE, "delete dialog missing on reopen")
        NotesE2eHarness.clickSafe(device, By.text(DELETE_DESCRIPTION), "delete confirm button missing")

        NotesE2eHarness.waitText(
            device,
            NotesE2eHarness.SEARCH_PLACEHOLDER,
            "should return to notes list after confirming editor delete",
        )
        assertTrue(
            "confirmed-deleted note is still listed",
            NotesE2eHarness.pollUntil { device.findObject(By.text(EDITOR_DELETE_TITLE)) == null },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val DELETE_DESCRIPTION = "Delete"
        private const val CANCEL_LABEL = "Cancel"
        private const val DELETE_CONFIRM_TITLE = "Delete note?"
        private const val MULTI_NOTE_ONE = "Journey Delete One"
        private const val MULTI_NOTE_TWO = "Journey Delete Two"
        private const val EDITOR_DELETE_TITLE = "Journey Editor Delete"
        private const val EDITOR_DELETE_BODY = "Editor delete body content"
    }
}
