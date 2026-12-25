package com.vayunmathur.notes.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.vayunmathur.library.wearlink.notes.WearNote
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class WearNotesUiTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun wearNoteHidesEditForBodyTruncatedTitleTruncatedAndRichNotes() {
        var note by mutableStateOf(
            WearNote(syncId = "n1", title = "Editable", body = "Short body", updatedAt = 100L),
        )
        rule.setContent {
            WearNoteContent(note = note, onEdit = {}, onDelete = {})
        }
        rule.onAllNodesWithText("Edit").assertCountEquals(1)

        note = note.copy(bodyTruncated = true)
        rule.waitForIdle()
        rule.onAllNodesWithText("Edit").assertCountEquals(0)

        note = note.copy(bodyTruncated = false, titleTruncated = true)
        rule.waitForIdle()
        rule.onAllNodesWithText("Edit").assertCountEquals(0)

        note = note.copy(titleTruncated = false, textOnly = false)
        rule.waitForIdle()
        rule.onAllNodesWithText("Edit").assertCountEquals(0)
    }

    @Test
    fun wearEditorPreservesUnsavedEditsAcrossBackgroundSyncUpdates() {
        var syncId by mutableStateOf<String?>("n1")
        var initialTitle by mutableStateOf("Initial Title")
        var initialBody by mutableStateOf("Initial Body")
        var savedTitle = ""
        var savedBody = ""

        rule.setContent {
            WearNoteEditorContent(
                initialTitle = initialTitle,
                initialBody = initialBody,
                onSave = { t, b ->
                    savedTitle = t
                    savedBody = b
                },
                onDone = {},
                syncId = syncId,
            )
        }

        rule.onNodeWithText("Initial Title").performTextReplacement("Edited Title")
        rule.onNodeWithText("Initial Body").performTextReplacement("Edited Body")

        // Simulate a background sync changing the note in WearNotesStore while editing.
        initialTitle = "Remote Overwrite"
        initialBody = "Remote Body"
        rule.waitForIdle()

        rule.onNodeWithText("Save").performClick()
        assertEquals("Edited Title", savedTitle)
        assertEquals("Edited Body", savedBody)

        // Switching to a different note syncId resets the editor fields to the new note.
        syncId = "n2"
        initialTitle = "Second Note"
        initialBody = "Second Body"
        rule.waitForIdle()
        rule.onNodeWithText("Save").performClick()
        assertEquals("Second Note", savedTitle)
        assertEquals("Second Body", savedBody)
    }

    @Test
    fun wearEditorDisablesSaveWhenBlank() {
        var saved = 0
        var done = 0
        rule.setContent {
            WearNoteEditorContent(
                initialTitle = "   ",
                initialBody = "",
                onSave = { _, _ -> saved++ },
                onDone = { done++ },
            )
        }
        rule.onNodeWithText("Save").performClick()
        assertEquals(0, saved)
        assertEquals(0, done)
    }

    @Test
    fun wearNoteMissingShowsNotFound() {
        rule.setContent {
            WearNoteContent(note = null, onEdit = {}, onDelete = {})
        }
        rule.onAllNodesWithText("Note not found").assertCountEquals(1)
    }

    @Test
    fun wearDeleteNoteContentCancelsAndConfirms() {
        var confirmed = 0
        var cancelled = 0
        var title by mutableStateOf("Trip ideas")
        rule.setContent {
            WearDeleteNoteContent(
                noteTitle = title,
                onConfirm = { confirmed++ },
                onCancel = { cancelled++ },
            )
        }
        rule.onAllNodesWithText("Delete note?").assertCountEquals(1)
        rule.onAllNodesWithText("\"Trip ideas\" will be permanently deleted.").assertCountEquals(1)
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelled)
        assertEquals(0, confirmed)

        title = ""
        rule.waitForIdle()
        rule.onAllNodesWithText("This note will be permanently deleted.").assertCountEquals(1)
        rule.onNodeWithText("Delete").performClick()
        assertEquals(1, confirmed)
        assertEquals(1, cancelled)
    }
}
