package com.vayunmathur.todo.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.data.getLists
import com.vayunmathur.todo.domain.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for list management (create/edit/delete dialogs Cancel & Confirm, colors,
 * sections add/reorder/remove, tasks moving to Inbox on delete) and every smart/tag view.
 */
@RunWith(AndroidJUnit4::class)
class TodoListManagementE2eTest {

    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun createList_cancelDiscards_saveWithColorAndSectionsCreatesAndOpensList() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)

        // Cancel on New list dialog creates nothing.
        TodoE2eHarness.openDrawer(device)
        TodoE2eHarness.scrollDrawerUntilFound(By.text("New list"), device)!!.click()
        assertNotNull(
            "New list dialog never opened",
            device.wait(Until.findObject(By.text("Name")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val cancelFields = device.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS))
        assertTrue(cancelFields.isNotEmpty())
        cancelFields[0].setText("Discarded List")
        TodoE2eHarness.clickDialogButton("New list", "Cancel", dev = device)
        assertTrue(
            "cancelled list must not be saved",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getLists().none { it.name == "Discarded List" } },
        )

        // Create list with color, sections, reorder section up, remove extra section, then Save.
        val newListBtn = TodoE2eHarness.scrollDrawerUntilFound(By.text("New list"), device)
        assertNotNull("New list item missing in drawer", newListBtn)
        newListBtn!!.click()
        assertNotNull(
            "New list dialog never reopened",
            device.wait(Until.findObject(By.text("Name")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val fields = device.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS))
        fields[0].setText("Work")
        device.wait(Until.findObject(By.desc("Blue")), TodoE2eHarness.SHORT_TIMEOUT_MS)?.click()

        // Add three sections: Backlog, Active, Temp.
        assertNotNull(
            "New section field missing",
            TodoE2eHarness.scrollDialogUntilFound(By.text("New section"), device),
        )
        for (section in listOf("Backlog", "Active", "Temp")) {
            TodoE2eHarness.scrollDialogUntilFound(By.text("New section"), device)
            val currentField = device.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)).last()
            currentField.setText(section)
            device.wait(Until.findObject(By.text("Add")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
            assertNotNull(
                "section '$section' never appeared in dialog",
                device.wait(Until.findObject(By.text(section)), TodoE2eHarness.SHORT_TIMEOUT_MS),
            )
        }
        // Move second section ("Active") up so order becomes [Active, Backlog, Temp], then remove Temp.
        device.findObjects(By.desc("Move section up")).first().click()
        device.findObjects(By.desc("Remove section")).last().click()
        assertTrue(
            "Temp section was not removed",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text("Temp")) == null
            },
        )

        TodoE2eHarness.clickDialogButton("New list", "Save", dev = device)
        assertNotNull(
            "saving a new list did not navigate to Search Work",
            device.wait(Until.findObject(By.text("Search Work")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "saved list with reordered sections not found in repository",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                val saved = TodoE2eHarness.sync { TodoE2eHarness.repo.getLists().firstOrNull { it.name == "Work" } }
                saved != null && saved.sections == listOf("Active", "Backlog")
            },
        )

        // Seed a task into the Active section and verify the Active section header renders.
        val workId = TodoE2eHarness.sync { TodoE2eHarness.repo.getLists().first { it.name == "Work" }.syncId }
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "list-sec-task",
                title = "Sprint Review",
                listSyncId = workId,
                section = "Active",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        assertNotNull(
            "Active section header missing in Work list",
            device.wait(Until.findObject(By.text("Active")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Sprint Review task missing in Work list",
            device.wait(Until.findObject(By.text("Sprint Review")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
    }

    @Test
    fun editAndDeleteList_cancelKeepsList_confirmMovesTasksToInbox() {
        TodoE2eHarness.seedLists(
            TodoList(
                syncId = "lm-list-1",
                name = "Errands",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "lm-task-1",
                title = "Buy Postage Stamps",
                listSyncId = "lm-list-1",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Errands", "Search Errands", device)
        assertNotNull(
            "seeded task missing in Errands",
            device.wait(Until.findObject(By.text("Buy Postage Stamps")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Open Edit list dialog from drawer and rename Errands -> Chores.
        TodoE2eHarness.openDrawer(device)
        TodoE2eHarness.openEditListFromDrawer("Errands", device)
        val fields = device.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS))
        assertTrue(fields.isNotEmpty())
        fields[0].setText("Chores")
        TodoE2eHarness.clickDialogButton("Edit list", "Save", dev = device)
        assertTrue(
            "renamed list Chores not persisted",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getLists().any { it.name == "Chores" } }
            },
        )

        // Reopen Edit list for Chores -> tap Delete list -> Cancel keeps list.
        if (device.findObject(By.text("New list")) == null) {
            TodoE2eHarness.openDrawer(device)
        }
        TodoE2eHarness.openEditListFromDrawer("Chores", device)
        val deleteListBtn = TodoE2eHarness.scrollDialogUntilFound(By.text("Delete list"), device)
        assertNotNull("Delete list button missing in Edit list dialog", deleteListBtn)
        deleteListBtn!!.click()
        assertNotNull(
            "Delete list dialog message missing",
            device.wait(Until.findObject(By.text("Tasks move to Inbox.")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton("Delete \"Chores\"?", "Cancel", dev = device)
        assertTrue(
            "Chores must survive Delete list Cancel",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getLists().any { it.name == "Chores" } },
        )

        // Tap Delete list again -> Confirm Delete -> falls back to Inbox and moves task to Inbox.
        val deleteListBtn2 = TodoE2eHarness.scrollDialogUntilFound(By.text("Delete list"), device)
        assertNotNull("Delete list button missing after Cancel", deleteListBtn2)
        deleteListBtn2!!.click()
        TodoE2eHarness.clickDialogButton("Delete \"Chores\"?", "Delete", dev = device)
        assertNotNull(
            "deleting current list did not navigate back to Search Inbox",
            device.wait(Until.findObject(By.text(TodoE2eHarness.SEARCH_INBOX)), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "task from deleted list did not move to Inbox",
            device.wait(Until.findObject(By.text("Buy Postage Stamps")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "deleted list still present in repository",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getLists().none { it.syncId == "lm-list-1" } },
        )
        assertNull(
            "task listSyncId was not cleared to Inbox",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("lm-task-1")?.listSyncId },
        )
    }

    @Test
    fun smartViews_everyViewShowsExactMatchingTasks() {
        TodoE2eHarness.seedLists(
            TodoList(
                syncId = "sv-list-shop",
                name = "Shopping",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "sv-inbox",
                title = "Inbox Plain",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "sv-overdue",
                title = "Overdue Due Task",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "sv-upcoming",
                title = "Future Flight",
                dueAt = TodoE2eHarness.FIXED_FUTURE_DUE_EARLY_MS,
                position = 3.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "sv-priority",
                title = "Urgent Fix",
                priority = 1,
                tags = listOf("alpha"),
                position = 4.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "sv-completed",
                title = "Finished Task",
                done = true,
                completedAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                position = 5.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "sv-habit",
                title = "Daily Walk",
                recurrence = Recurrence.Daily().serialize(),
                position = 6.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "sv-grocery",
                title = "1 kg Rice",
                listSyncId = "sv-list-shop",
                position = 7.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )

        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        // Today
        assertNotNull(device.wait(Until.findObject(By.text("Overdue Due Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertNull(device.findObject(By.text("Future Flight")))

        // Inbox (listSyncId == null)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        assertNotNull(device.wait(Until.findObject(By.text("Inbox Plain")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertNull(device.findObject(By.text("1 kg Rice")))

        // Upcoming
        TodoE2eHarness.openDrawerView("Upcoming", TodoE2eHarness.SEARCH_UPCOMING, device)
        assertNotNull(device.wait(Until.findObject(By.text("Later")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text("Future Flight")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertNull(device.findObject(By.text("Overdue Due Task")))

        // Habits
        TodoE2eHarness.openDrawerView("Habits", TodoE2eHarness.SEARCH_HABITS, device)
        assertNotNull(device.wait(Until.findObject(By.text("Daily Walk")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertNull(device.findObject(By.text("Inbox Plain")))

        // Groceries (from Shopping list, quantity parsed to "1 kg" chip + "Rice" title)
        TodoE2eHarness.openDrawerView("Groceries", TodoE2eHarness.SEARCH_GROCERIES, device)
        assertNotNull(device.wait(Until.findObject(By.text("Rice")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text("1 kg")), TodoE2eHarness.SHORT_TIMEOUT_MS))

        // Priority
        TodoE2eHarness.openDrawerView("Priority", TodoE2eHarness.SEARCH_PRIORITY, device)
        assertNotNull(device.wait(Until.findObject(By.text("Urgent Fix")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertNull(device.findObject(By.text("Inbox Plain")))

        // All tasks
        TodoE2eHarness.openDrawerView("All tasks", TodoE2eHarness.SEARCH_ALL, device)
        assertNotNull(device.wait(Until.findObject(By.text("Inbox Plain")), TodoE2eHarness.CONTENT_TIMEOUT_MS))

        // Completed
        TodoE2eHarness.openDrawerView("Completed", TodoE2eHarness.SEARCH_COMPLETED, device)
        assertNotNull(device.wait(Until.findObject(By.text("Finished Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS))

        // Tag view (#alpha)
        TodoE2eHarness.openDrawerView("alpha", "Search #alpha", device)
        assertNotNull(device.wait(Until.findObject(By.text("Urgent Fix")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }
}
