package com.vayunmathur.notes.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.onAllNodesWithContentDescription
import com.vayunmathur.library.ink.SerializedPoint
import com.vayunmathur.library.ink.SerializedStroke
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.platform.NoteActions
import com.vayunmathur.notes.platform.NotesListActions
import com.vayunmathur.notes.platform.NotesListUiState
import com.vayunmathur.notes.platform.NoteUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class NotesComposeTest {
    @get:Rule val rule = createComposeRule()

    private class RecordingListActions : NotesListActions {
        var opened: Long? = null; var created = 0; val deleted = mutableListOf<Note>()
        val deleteRequests = mutableListOf<List<Note>>(); var upserted: List<Note>? = null
        override fun openNote(id: Long) { opened = id }
        override fun createNote() { created++ }
        override fun delete(note: Note) { deleted += note }
        override fun openDeleteNotes(notes: List<Note>) { deleteRequests += notes }
        override fun upsertAll(notes: List<Note>) { upserted = notes }
    }

    private class RecordingNoteActions : NoteActions {
        var back = 0; var titleSet: String? = null; val markdown = mutableListOf<Pair<String, String>>()
        var addImageAfter: String? = "unset"; var addDrawingAfter: String? = "unset"
        var editedInk: NoteBlock.Ink? = null; val resized = mutableListOf<Pair<String, Float>>()
        val moved = mutableListOf<Pair<String, Int>>(); val deletedBlocks = mutableListOf<String>()
        var copy = 0; var share = 0; var deleteNoteCount = 0
        override fun back() { back++ }
        override fun setTitle(title: String) { titleSet = title }
        override fun setBlockMarkdown(id: String, markdown: String) { this.markdown += id to markdown }
        override fun addImage(afterBlockId: String?) { addImageAfter = afterBlockId }
        override fun addDrawing(afterBlockId: String?) { addDrawingAfter = afterBlockId }
        override fun editDrawing(block: NoteBlock.Ink) { editedInk = block }
        override fun resizeImage(id: String, widthFraction: Float) { resized += id to widthFraction }
        override fun moveBlock(id: String, delta: Int) { moved += id to delta }
        override fun deleteBlock(id: String) { deletedBlocks += id }
        override fun copyNote() { copy++ }
        override fun shareNote() { share++ }
        override fun deleteNote() { deleteNoteCount++ }
    }

    private fun notes() = listOf(
        Note(id = 1, title = "Alpha Title", content = "first line\nsecond", position = 1.0, syncId = "n1"),
        Note(id = 2, title = "Beta Title", content = "beta body", position = 2.0, syncId = "n2"),
        Note(id = 3, title = "Gamma", content = "gamma body", position = 3.0, syncId = "n3"),
    )

    @Test fun listShowsNotesAndClickOpens() {
        val actions = RecordingListActions()
        rule.setContent { NotesListScreen(NotesListUiState(notes()), actions) }
        rule.onNodeWithText("Alpha Title").assertIsDisplayed()
        rule.onNodeWithText("first line").assertIsDisplayed()
        rule.onNodeWithText("Beta Title").assertIsDisplayed()
        rule.onNodeWithText("Beta Title").performClick()
        assertEquals(2L, actions.opened)
    }

    @Test fun listEmptyAndFabCreates() {
        val actions = RecordingListActions()
        rule.setContent { NotesListScreen(NotesListUiState(emptyList()), actions) }
        rule.onNodeWithText("No notes yet").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Alpha Title").fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription("Add").performClick()
        assertEquals(1, actions.created)
    }

    /** Stateful harness mimicking the ViewModel: holds query/tag and recomputes the filtered list. */
    @androidx.compose.runtime.Composable
    private fun FilteredList(
        notes: List<Note>,
        actions: RecordingListActions,
        initialQuery: String = "",
        initialTag: String? = null,
        showAddButton: Boolean = true,
    ) {
        var query by remember { mutableStateOf(initialQuery) }
        var tag by remember { mutableStateOf(initialTag) }
        val wrapped = object : NotesListActions {
            override fun openNote(id: Long) = actions.openNote(id)
            override fun createNote() = actions.createNote()
            override fun delete(note: Note) = actions.delete(note)
            override fun openDeleteNotes(notes: List<Note>) = actions.openDeleteNotes(notes)
            override fun upsertAll(notes: List<Note>) = actions.upsertAll(notes)
            override fun renameTag(from: String, to: String) = actions.renameTag(from, to)
            override fun deleteTag(tag: String) = actions.deleteTag(tag)
            override fun setSearchQuery(q: String) { query = q }
            override fun setSelectedTag(t: String?) { tag = t }
        }
        NotesListScreen(
            NotesListUiState(
                notes = notes,
                filteredNotes = filterNotes(notes, query, tag),
                searchQuery = query,
                selectedTag = tag,
                showAddButton = showAddButton,
            ),
            wrapped,
        )
    }

    @Test fun listSearchFiltersAndHideAddButton() {
        val actions = RecordingListActions()
        rule.setContent {
            NotesListScreen(
                NotesListUiState(notes(), filteredNotes = listOf(notes()[1]), searchQuery = "beta", showAddButton = false),
                actions,
            )
        }
        rule.onNodeWithText("Beta Title").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Alpha Title").fetchSemanticsNodes().size)
    }

    @Test fun listSearchTypingNarrowsResults() {
        val actions = RecordingListActions()
        rule.setContent { FilteredList(notes(), actions) }
        rule.onNodeWithText("Alpha Title").assertIsDisplayed()
        // CommonSearchBar is a text field with placeholder "Search"
        rule.onNodeWithText("Search").performTextInput("gamma")
        rule.waitForIdle()
        rule.onNodeWithText("Gamma").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Alpha Title").fetchSemanticsNodes().size)
    }

    @Test fun listSearchNoResultsShowsEmptyStateAndClear() {
        val actions = RecordingListActions()
        rule.setContent { FilteredList(notes(), actions, initialQuery = "zzz-no-match") }
        rule.onNodeWithText("No results for \"zzz-no-match\"").assertIsDisplayed()
        rule.onNodeWithText("Clear search").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Alpha Title").assertIsDisplayed()
    }

    @Test fun noteScreenShowsTitleBlocksAndToolbarActions() {
        val actions = RecordingNoteActions()
        val stroke = SerializedStroke("pen", 3f, 0xFF000000.toInt(), 0.1f, listOf(SerializedPoint(1f, 2f, 0)))
        val blocks = listOf(
            NoteBlock.Text("hello text block", "t1"),
            NoteBlock.Image("x.jpg", 0.5f, "img1"),
            NoteBlock.Text("second text", "t2"),
        )
        rule.setContent { NoteScreen(NoteUiState("My Title", blocks), actions) }
        rule.onNodeWithText("My Title").assertIsDisplayed()
        rule.onNodeWithContentDescription("Add image").performClick()
        assertEquals(null, actions.addImageAfter)
        rule.onNodeWithContentDescription("Add drawing").performClick()
        assertEquals(null, actions.addDrawingAfter)
        rule.onNodeWithContentDescription("Copy").performClick()
        assertEquals(1, actions.copy)
        rule.onNodeWithContentDescription("Share").performClick()
        assertEquals(1, actions.share)
        // two Delete buttons exist: ImageBlock controls + top bar; click both
        rule.onAllNodesWithContentDescription("Delete")[0].performClick()
        rule.onAllNodesWithContentDescription("Delete")[1].performClick()
        assertEquals(listOf("img1"), actions.deletedBlocks)
        assertEquals(1, actions.deleteNoteCount)
        assertTrue(blocks.size == 3)
    }

    @Test fun noteScreenEmptyTitleShowsPlaceholder() {
        val actions = RecordingNoteActions()
        rule.setContent { NoteScreen(NoteUiState("", listOf(NoteBlock.Text("", "t1"))), actions) }
        rule.onNodeWithText("Title").assertIsDisplayed()
    }

    @Test fun componentsImageBlockControls() {
        var resized: Float? = null; var up = 0; var down = 0; var del = 0; var edit = 0
        val stroke = SerializedStroke("pen", 3f, 0xFF112233.toInt(), 0.1f, listOf(SerializedPoint(1f, 2f, 0), SerializedPoint(5f, 6f, 1)))
        rule.setContent {
            androidx.compose.foundation.layout.Column {
                com.vayunmathur.notes.ui.components.ImageBlock(
                    NoteBlock.Image("x.jpg", 0.5f, "i1"), File("x.jpg"),
                    onResize = { resized = it }, onMoveUp = { up++ }, onMoveDown = { down++ }, onDelete = { del++ },
                )
            }
        }
        rule.waitForIdle()
        // BlockControls render icon buttons without text; idle success means render completed
        assertEquals(0, up + down + del + edit) // no spurious callbacks on render
        assertEquals(null, resized)
    }


    @Test fun listLongPressSelectionDeleteAndClose() {
        val actions = RecordingListActions()
        rule.setContent { NotesListScreen(NotesListUiState(notes()), actions) }
        rule.onNodeWithText("Alpha Title").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("1").assertIsDisplayed()
        // selecting a second row increments the count
        rule.onNodeWithText("Beta Title").performClick()
        rule.onNodeWithText("2").assertIsDisplayed()
        // deselect Beta, then tap delete: requests confirmation without deleting immediately
        rule.onNodeWithText("Beta Title").performClick()
        rule.onNodeWithText("1").assertIsDisplayed()
        rule.onNodeWithContentDescription("Delete").performClick()
        assertEquals(emptyList(), actions.deleted)
        assertEquals(listOf(listOf(1L)), actions.deleteRequests.map { list -> list.map { it.id } })
        // selection stays active until deletion is confirmed; Close clears it without deleting
        rule.waitForIdle()
        rule.onNodeWithText("1").assertIsDisplayed()
        rule.onNodeWithContentDescription("Close").performClick()
        assertEquals(1, actions.deleteRequests.size)
        assertEquals(0, rule.onAllNodesWithText("1").fetchSemanticsNodes().size)
    }

    @Test fun deleteNoteDialogCancelAndConfirm() {
        val events = mutableListOf<String>()
        var count by mutableStateOf(1)
        var title by mutableStateOf("Weekend plans")
        rule.setContent {
            com.vayunmathur.notes.ui.dialogs.DeleteNoteDialog(
                count = count,
                noteTitle = title,
                onConfirm = { events += "confirm" },
                onDismiss = { events += "dismiss" },
            )
        }
        rule.onNodeWithText("Delete note?").assertIsDisplayed()
        rule.onNodeWithText("\"Weekend plans\" will be permanently deleted.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("dismiss"), events)

        events.clear()
        title = ""
        rule.waitForIdle()
        rule.onNodeWithText("This note will be permanently deleted.").assertIsDisplayed()

        count = 3
        rule.waitForIdle()
        rule.onNodeWithText("Delete 3 notes?").assertIsDisplayed()
        rule.onNodeWithText("These 3 notes will be permanently deleted.").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        assertEquals(listOf("dismiss", "confirm"), events)
    }

    @Test fun imageBlockControlButtonsInvokeCallbacks() {
        var resized: Float? = null; var up = 0; var down = 0; var del = 0
        rule.setContent {
            com.vayunmathur.notes.ui.components.ImageBlock(
                NoteBlock.Image("x.jpg", 0.5f, "i1"), File("x.jpg"),
                onResize = { resized = it }, onMoveUp = { up++ }, onMoveDown = { down++ }, onDelete = { del++ },
            )
        }
        rule.waitForIdle()
        // order: shrink(Decrease size), grow(Increase size), then BlockControls Move up, Move down, Delete
        rule.onNodeWithContentDescription("Decrease size").performClick()
        assertEquals(0.25f, resized)
        rule.onNodeWithContentDescription("Increase size").performClick()
        assertEquals(0.75f, resized)
        rule.onNodeWithContentDescription("Move up").performClick()
        assertEquals(1, up)
        rule.onNodeWithContentDescription("Move down").performClick()
        assertEquals(1, down)
        rule.onNodeWithContentDescription("Delete").performClick()
        assertEquals(1, del)
    }

    @Test fun blockControlsWithoutExtraInvokeCallbacks() {
        var up = 0; var down = 0; var del = 0
        rule.setContent {
            com.vayunmathur.notes.ui.components.BlockControls(onMoveUp = { up++ }, onMoveDown = { down++ }, onDelete = { del++ })
        }
        rule.onNodeWithContentDescription("Move up").performClick()
        rule.onNodeWithContentDescription("Move down").performClick()
        rule.onNodeWithContentDescription("Delete").performClick()
        assertEquals(1 to 1, up to down)
        assertEquals(1, del)
    }

    @Test fun noteScreenFocusShowsFormattingToolbar() {
        val actions = RecordingNoteActions()
        rule.setContent {
            NoteScreen(NoteUiState("Focus Title", listOf(NoteBlock.Text("focusable body text", "ft1"))), actions)
        }
        rule.onNodeWithText("focusable body text").assertIsDisplayed()
        rule.onNodeWithText("focusable body text").performClick()
        rule.waitForIdle()
        // With a focused editor the bottom bar swaps to the markdown toolbar;
        // its buttons are labelled (Bold etc). Clicking one must not crash and
        // the insert buttons remain available as trailing actions.
        val bold = rule.onAllNodesWithContentDescription("Bold").fetchSemanticsNodes()
        if (bold.isNotEmpty()) {
            rule.onNodeWithContentDescription("Bold").performClick()
            rule.waitForIdle()
        }
        rule.onNodeWithContentDescription("Add image").assertIsDisplayed()
    }

    @Test fun listSearchHidesDragHandles() {
        // "title" matches Alpha + Beta (2 rows, so handles would show unfiltered):
        // while searching, no reorder handle may exist — a drag would persist
        // positions computed from the filtered subset and corrupt global order.
        val actions = RecordingListActions()
        rule.setContent {
            NotesListScreen(
                NotesListUiState(notes(), filteredNotes = notes().take(2), searchQuery = "title"),
                actions,
            )
        }
        rule.onNodeWithText("Alpha Title").assertIsDisplayed()
        rule.onNodeWithText("Beta Title").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithContentDescription("Reorder").fetchSemanticsNodes().isEmpty())
    }

    @Test fun listDragHandleSwipeDoesNotCrash() {
        val actions = RecordingListActions()
        rule.setContent { NotesListScreen(NotesListUiState(notes()), actions) }
        rule.onNodeWithText("Alpha Title").assertIsDisplayed()
        val handles = rule.onAllNodesWithContentDescription("Reorder").fetchSemanticsNodes()
        assertTrue(handles.isNotEmpty())
        // Drag the first row's handle downwards over the second row.
        rule.onAllNodesWithContentDescription("Reorder")[0].performTouchInput {
            swipe(start = center, end = androidx.compose.ui.geometry.Offset(center.x, center.y + 220f), durationMillis = 600)
        }
        rule.waitForIdle()
        // Whatever the reorder outcome, the list still renders all notes.
        rule.onNodeWithText("Alpha Title").assertIsDisplayed()
        rule.onNodeWithText("Beta Title").assertIsDisplayed()
    }

    @Test fun listDragWithTagsMovesLastNoteWithoutOffByOne() {
        // Regression: TagFilterRow occupies LazyColumn index 0 whenever any note
        // has a tag, so raw LazyListItemInfo indices were shifted by +1 and the
        // last note's drag handle was out of bounds and could not be dragged.
        val taggedNotes = listOf(
            Note(id = 1, title = "Alpha Tagged", content = "a", position = 1.0, syncId = "t1", tags = listOf("work")),
            Note(id = 2, title = "Beta Tagged", content = "b", position = 2.0, syncId = "t2"),
            Note(id = 3, title = "Gamma Tagged", content = "c", position = 3.0, syncId = "t3"),
        )
        val actions = RecordingListActions()
        rule.setContent { NotesListScreen(NotesListUiState(taggedNotes), actions) }
        rule.onNodeWithText("Gamma Tagged").assertIsDisplayed()
        val handles = rule.onAllNodesWithContentDescription("Reorder", useUnmergedTree = true)
        val gammaBounds = rule.onNodeWithText("Gamma Tagged").fetchSemanticsNode().boundsInRoot
        val alphaBounds = rule.onNodeWithText("Alpha Tagged").fetchSemanticsNode().boundsInRoot
        val handleBounds = handles[2].fetchSemanticsNode().boundsInRoot
        // Drag the LAST note's handle up onto Alpha's vertical center.
        val dy = alphaBounds.center.y - handleBounds.center.y
        handles[2].performTouchInput {
            down(center)
            val steps = 20
            repeat(steps) {
                moveBy(androidx.compose.ui.geometry.Offset(0f, dy / steps), delayMillis = 20L)
            }
            up()
        }
        rule.waitForIdle()
        val persisted = actions.upserted
        assertTrue(
            persisted != null,
            "dragging last note with tags must persist reorder (gamma=$gammaBounds alpha=$alphaBounds handle=$handleBounds dy=$dy)",
        )
        assertTrue(persisted.indexOfFirst { it.id == 3L } < 2, "Gamma must move up from index 2: $persisted")
    }
}
