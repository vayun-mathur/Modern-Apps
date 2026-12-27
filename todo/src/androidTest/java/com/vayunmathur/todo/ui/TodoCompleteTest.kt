package com.vayunmathur.todo.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Complete / uncomplete / undo / clear-completed / swipe journeys.
 */
@RunWith(AndroidJUnit4::class)
class TodoCompleteTest {
    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun createTodo_completeAndUncompleteInDetail_updatesListAndCompletedSection() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.createTodoViaFab(
            TASK_TITLE,
            expectedSearchPlaceholder = TodoE2eHarness.SEARCH_TODAY,
            dev = device,
        )

        // Open task and mark done via detail checkbox.
        device.findObject(By.text(TASK_TITLE))!!.click()
        assertNotNull(
            "todo editor never reopened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val checkbox = device.wait(Until.findObject(By.desc("Mark done")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("done checkbox never appeared", checkbox)
        checkbox!!.click()
        val checkedBox = device.wait(Until.findObject(By.desc("Mark not done")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("checkbox did not flip to Mark not done", checkedBox)
        assertTrue("todo is not marked done after toggle", checkedBox!!.isChecked)
        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)

        // Done tasks collapse into "Completed (1)" under All done!.
        val completedHeader = device.wait(Until.findObject(By.text("Completed (1)")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("completed section is not shown after returning", completedHeader)
        assertNotNull(
            "All done! state not shown when only task is completed",
            device.wait(Until.findObject(By.text("All done!")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        // Expand completed section, reopen task, and uncomplete it.
        completedHeader!!.click()
        val doneRow = device.wait(Until.findObject(By.text(TASK_TITLE)), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("completed task did not appear when Completed section expanded", doneRow)
        doneRow!!.click()
        assertNotNull(
            "todo editor never reopened from Completed section",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val uncheckBox = device.wait(Until.findObject(By.desc("Mark not done")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("checked box missing in detail", uncheckBox)
        uncheckBox!!.click()
        val reopenedBox = device.wait(Until.findObject(By.desc("Mark done")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("checkbox did not flip back to Mark done", reopenedBox)
        assertFalse("todo still checked after uncomplete", reopenedBox!!.isChecked)
        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)

        assertNotNull(
            "uncompleted task should reappear in open list",
            device.wait(Until.findObject(By.text(TASK_TITLE)), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Completed header should disappear once task is uncompleted",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.textStartsWith("Completed (")) == null
            },
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun listRow_completeUndoAndClearCompleted() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "cmp-row-1",
                title = "Undoable Task",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "cmp-row-2",
                title = "Open Sibling",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        assertNotNull(
            "seeded task missing",
            device.wait(Until.findObject(By.text("Undoable Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Tap checkbox on first row -> snackbar "Task completed" + "Undo".
        val checkboxes = device.findObjects(By.desc("Mark done"))
        assertTrue("expected two checkboxes", checkboxes.size >= 2)
        checkboxes[0].click()
        val undoButton = device.wait(Until.findObject(By.text("Undo")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("Undo snackbar action never appeared", undoButton)
        undoButton!!.click()

        // Both tasks should be open again after Undo.
        assertTrue(
            "Undo did not restore task to open state",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("Undoable Task")) != null &&
                    device.findObject(By.textStartsWith("Completed (")) == null
            },
        )

        // Complete again and clear the completed section via "Clear".
        device.findObjects(By.desc("Mark done")).first().click()
        assertNotNull(
            "Completed (1) header never appeared",
            device.wait(Until.findObject(By.text("Completed (1)")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val clearButton = device.wait(Until.findObject(By.text("Clear")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("Clear completed button missing", clearButton)
        clearButton!!.click()

        assertTrue(
            "Completed section did not disappear after Clear",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.textStartsWith("Completed (")) == null
            },
        )
        assertTrue(
            "cleared task should be deleted from repository",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getAll().size } == 1
            },
        )
    }

    @Test
    fun listRow_swipeRightCompletes_swipeLeftDeletesWithUndo() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "swipe-complete-1",
                title = "Swipe To Complete",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "swipe-delete-2",
                title = "Swipe To Delete",
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)

        val completeRow = device.wait(Until.findObject(By.text("Swipe To Complete")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("Swipe To Complete row missing", completeRow)
        TodoE2eHarness.swipeRow(completeRow!!, startToEnd = true, dev = device)
        assertTrue(
            "swipe right did not complete task",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("swipe-complete-1")?.done == true }
            },
        )

        // Wait for Swipe To Complete to leave the open list so Swipe To Delete settles at its new y.
        TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
            device.findObject(By.text("Swipe To Complete")) == null
        }
        android.os.SystemClock.sleep(350L)

        val deleteRow = TodoE2eHarness.waitFor(By.text("Swipe To Delete"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device)
        assertNotNull("Swipe To Delete row missing", deleteRow)
        TodoE2eHarness.swipeRow(deleteRow!!, startToEnd = false, dev = device)
        assertTrue(
            "swipe left did not delete task",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("swipe-delete-2")?.deleted == true }
            },
        )
        // Wait for the delete snackbar ("Task deleted") to reach the front of SnackbarHostState
        // behind the earlier "Task completed" snackbar before tapping Undo.
        assertNotNull(
            "delete snackbar message missing",
            TodoE2eHarness.waitFor(By.text("Task deleted"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device),
        )
        val undo = TodoE2eHarness.waitFor(By.text("Undo"), TodoE2eHarness.SHORT_TIMEOUT_MS, device)
        assertNotNull("Undo snackbar after swipe delete missing", undo)
        undo!!.click()
        assertTrue(
            "Undo after swipe delete did not restore task",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("swipe-delete-2")?.deleted == false }
            },
        )
    }

    private companion object {
        private const val TASK_TITLE = "Journey Done Alpha"
    }
}
