package com.vayunmathur.todo.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journeys for todo: search filtering and clearing, title/notes editing persistence,
 * delete confirmation dialog (Cancel and Confirm), plus editor overflow Duplicate and Move to list.
 */
@RunWith(AndroidJUnit4::class)
class TodoEffectJourneyTest {

    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun search_twoTodos_filtersToMatchOnly_andClearRestoresBoth() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.createTodoViaFab(ALPHA_TITLE, dev = device)
        TodoE2eHarness.createTodoViaFab(BETA_TITLE, dev = device)

        val search = device.wait(Until.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("search field never appeared", search)
        search!![0].click()
        search[0].setText(QUERY_BETA)
        assertTrue(
            "matching todo never appeared under search",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(BETA_TITLE)) != null
            },
        )
        assertTrue(
            "non-matching todo is still listed; search did not filter",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(ALPHA_TITLE)) == null
            },
        )

        val clear = device.wait(Until.findObject(By.desc("Close")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("clear search button missing", clear)
        clear!!.click()
        assertTrue(
            "both todos did not reappear after clearing search",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(ALPHA_TITLE)) != null &&
                    device.findObject(By.text(BETA_TITLE)) != null
            },
        )
    }

    @Test
    fun editTitleAndNotes_reopen_persists() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.createTodoViaFab(ALPHA_TITLE, "Initial note", dev = device)

        device.findObject(By.text(ALPHA_TITLE))!!.click()
        assertNotNull(
            "todo editor never reopened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val fields = device.wait(Until.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields never appeared", fields)
        fields!![0].click()
        fields[0].setText(EDITED_TITLE)
        if (fields.size > 1) {
            fields[1].click()
            fields[1].setText(EDITED_NOTES)
        }
        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)

        assertTrue(
            "edited title never appeared in the list",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(EDITED_TITLE)) != null
            },
        )
        assertTrue(
            "edited notes never appeared in the list",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(EDITED_NOTES)) != null
            },
        )
        assertTrue(
            "old title still listed after the edit",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(ALPHA_TITLE)) == null
            },
        )
    }

    @Test
    fun delete_fromEditor_cancelKeepsTask_confirmRemovesRow() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.createTodoViaFab(DELETE_TITLE, dev = device)

        device.findObject(By.text(DELETE_TITLE))!!.click()
        assertNotNull(
            "todo editor never reopened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // First test Cancel on "Delete task?" dialog.
        val deleteAction = device.wait(Until.findObject(By.desc("Delete")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("delete action never appeared in the todo editor", deleteAction)
        deleteAction!!.click()
        assertNotNull(
            "Delete task? dialog title missing",
            device.wait(Until.findObject(By.text(DELETE_DIALOG_TITLE)), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Delete task? dialog message missing",
            device.wait(Until.findObject(By.text("Deleted across synced devices.")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton(DELETE_DIALOG_TITLE, "Cancel", dev = device)
        assertTrue(
            "Delete task? dialog did not close on Cancel",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(DELETE_DIALOG_TITLE)) == null
            },
        )
        assertNotNull("editor should stay open after Cancel", device.findObject(By.text("Notes")))
        assertTrue(
            "task must remain in repository after Cancel",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getAll().any { it.title == DELETE_TITLE } },
        )

        // Now test Confirm ("Delete") on "Delete task?" dialog.
        device.findObject(By.desc("Delete"))!!.click()
        TodoE2eHarness.clickDialogButton(DELETE_DIALOG_TITLE, "Delete", dev = device)
        assertNotNull(
            "did not return to list after confirming delete",
            device.wait(Until.findObject(By.text(TodoE2eHarness.SEARCH_TODAY)), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "deleted todo is still listed",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(DELETE_TITLE)) == null
            },
        )
        assertTrue(
            "deleted todo still active in repository",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getAll().none { it.title == DELETE_TITLE } },
        )
    }

    @Test
    fun editorOverflow_duplicateAndMoveToListWithCancelAndPick() {
        TodoE2eHarness.seedLists(
            TodoList(
                syncId = "eff-list-proj",
                name = "Projects",
                sections = listOf("Phase 1", "Phase 2"),
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "eff-master-1",
                title = "Master Plan",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )

        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        device.wait(Until.findObject(By.text("Master Plan")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "todo editor never opened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Duplicate from overflow menu.
        val more = device.wait(Until.findObject(By.desc("More")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("overflow menu button missing", more)
        more!!.click()
        val duplicate = device.wait(Until.findObject(By.text("Duplicate")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("Duplicate menu item missing", duplicate)
        duplicate!!.click()
        assertTrue(
            "duplicate task was not created",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getAll().count { it.title == "Master Plan" } } == 2
            },
        )

        // Move to list dialog: first Cancel, then pick section "Phase 1".
        device.wait(Until.findObject(By.desc("More")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Move to…")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Move list dialog never appeared",
            device.wait(Until.findObject(By.text("Projects")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton("List", "Cancel", dev = device)
        assertTrue(
            "Move dialog did not close on Cancel",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text("Phase 1")) == null
            },
        )

        device.wait(Until.findObject(By.desc("More")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Move to…")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        val sectionItem = device.wait(Until.findObject(By.text("Phase 1")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("section Phase 1 missing in move picker", sectionItem)
        sectionItem!!.click()
        assertTrue(
            "task chip did not update to Projects / Phase 1",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("Projects / Phase 1")) != null
            },
        )
        val moved = TodoE2eHarness.sync {
            TodoE2eHarness.repo.getAll().firstOrNull { it.listSyncId == "eff-list-proj" }
        }
        assertNotNull("moved task missing in repository", moved)
        assertEquals("Phase 1", moved!!.section)
    }

    private companion object {
        private const val DELETE_DIALOG_TITLE = "Delete task?"
        private const val ALPHA_TITLE = "Journey Effect Alpha"
        private const val BETA_TITLE = "Journey Effect Beta"
        private const val EDITED_TITLE = "Journey Effect Edited"
        private const val EDITED_NOTES = "Updated journey notes"
        private const val DELETE_TITLE = "Journey Effect Delete Me"
        private const val QUERY_BETA = "Beta"
    }
}
