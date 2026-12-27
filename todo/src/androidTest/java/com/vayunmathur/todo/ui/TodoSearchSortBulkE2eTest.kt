package com.vayunmathur.todo.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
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
 * E2E journeys for sorting (all 5 SortModes + manual drag handle), searching across
 * titles/notes/tags, and bulk selection actions (select all, priority, move Cancel & Confirm,
 * date picker Cancel & shortcut reschedule, complete, delete + undo, exit selection).
 */
@RunWith(AndroidJUnit4::class)
class TodoSearchSortBulkE2eTest {
    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun sortMenu_allFiveModesReorderTasksDeterministically() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "sort-charlie",
                title = "Charlie Task",
                position = 1.0,
                priority = 3,
                dueAt = TodoE2eHarness.FIXED_FUTURE_DUE_EARLY_MS,
                createdAt = 1_000_000L,
            ),
            Todo(
                syncId = "sort-alpha",
                title = "Alpha Task",
                position = 2.0,
                priority = 1,
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                createdAt = 3_000_000L,
            ),
            Todo(
                syncId = "sort-bravo",
                title = "Bravo Task",
                position = 3.0,
                priority = 2,
                dueAt = TodoE2eHarness.FIXED_FUTURE_DUE_LATE_MS,
                createdAt = 2_000_000L,
            ),
        )

        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)

        // Manual (default): Charlie (1.0) < Alpha (2.0) < Bravo (3.0), with drag handle visible.
        assertVerticalOrder(device, "Charlie Task", "Alpha Task", "Bravo Task")
        assertNotNull(
            "manual sort drag handle missing",
            device.wait(Until.findObject(By.desc("Reorder task")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        // Name: Alpha < Bravo < Charlie.
        pickSortMode(device, "Name")
        assertVerticalOrder(device, "Alpha Task", "Bravo Task", "Charlie Task")

        // Priority: Alpha (P1) < Bravo (P2) < Charlie (P3).
        pickSortMode(device, "Priority")
        assertVerticalOrder(device, "Alpha Task", "Bravo Task", "Charlie Task")

        // Due date: Overdue Alpha (2020) < Later Charlie (2099-06) < Later Bravo (2100-01).
        pickSortMode(device, "Due date")
        assertNotNull(
            "Overdue header missing under Due date sort",
            device.wait(Until.findObject(By.text("Overdue")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Later header missing under Due date sort",
            device.wait(Until.findObject(By.text("Later")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertVerticalOrder(device, "Alpha Task", "Charlie Task", "Bravo Task")

        // Newest first: Alpha (3M) < Bravo (2M) < Charlie (1M).
        pickSortMode(device, "Newest first")
        assertVerticalOrder(device, "Alpha Task", "Bravo Task", "Charlie Task")

        // Back to Manual: Charlie < Alpha < Bravo.
        pickSortMode(device, "Manual")
        assertVerticalOrder(device, "Charlie Task", "Alpha Task", "Bravo Task")
    }

    @Test
    fun search_matchesTitleNotesAndTags_andClearsCleanly() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "srch-1",
                title = "Pay Electricity",
                notes = "Account reference 9981",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "srch-2",
                title = "Call Dentist",
                tags = listOf("healthcheck"),
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )

        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)

        // Search by note body.
        setSearch(device, "9981")
        assertTrue(
            "note-body search did not match Pay Electricity exclusively",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("Pay Electricity")) != null &&
                    device.findObject(By.text("Call Dentist")) == null
            },
        )

        // Search by tag.
        setSearch(device, "healthcheck")
        assertTrue(
            "tag search did not match Call Dentist exclusively",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("Call Dentist")) != null &&
                    device.findObject(By.text("Pay Electricity")) == null
            },
        )

        // Clear restores both rows.
        device.wait(Until.findObject(By.desc("Close")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "clearing search did not restore both rows",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("Pay Electricity")) != null &&
                    device.findObject(By.text("Call Dentist")) != null
            },
        )
    }

    @Test
    fun bulkSelection_selectAllPriorityMoveDateCompleteDeleteUndoAndExit() {
        TodoE2eHarness.seedLists(
            TodoList(
                syncId = "blk-archive",
                name = "Archive",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "blk-1",
                title = "Bulk Alpha",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "blk-2",
                title = "Bulk Beta",
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )

        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)

        // Long-press Bulk Alpha -> BulkActionBar ("1 selected"), then Select all -> "2 selected".
        device.wait(Until.findObject(By.text("Bulk Alpha")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.longClick()
        assertNotNull(
            "BulkActionBar did not enter 1 selected",
            device.wait(Until.findObject(By.text("1 selected")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc("More")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Select all")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Select all did not select 2 items",
            device.wait(Until.findObject(By.text("2 selected")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        // Bulk Priority 2.
        device.wait(Until.findObject(By.desc("More")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Priority 2")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "bulk priority 2 did not apply to both tasks",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync {
                    TodoE2eHarness.repo.getBySyncId("blk-1")?.priority == 2 &&
                        TodoE2eHarness.repo.getBySyncId("blk-2")?.priority == 2
                }
            },
        )

        // Bulk Move dialog Cancel then Confirm -> moves both to Archive.
        // Wait for BulkActionBar from the previous priority action to exit cleanly first.
        TodoE2eHarness.waitFor(By.text(TodoE2eHarness.SEARCH_INBOX), TodoE2eHarness.CONTENT_TIMEOUT_MS, device)
        TodoE2eHarness.waitFor(By.text("Bulk Alpha"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device)!!.longClick()
        assertNotNull(
            "BulkActionBar did not re-enter 1 selected",
            TodoE2eHarness.waitFor(By.text("1 selected"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device),
        )
        TodoE2eHarness.waitFor(By.text("Bulk Beta"), TodoE2eHarness.SHORT_TIMEOUT_MS, device)!!.click()
        assertNotNull(TodoE2eHarness.waitFor(By.text("2 selected"), TodoE2eHarness.SHORT_TIMEOUT_MS, device))
        device.findObject(By.desc("More"))!!.click()
        device.wait(Until.findObject(By.text("Move to…")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "BulkMoveDialog never appeared",
            device.wait(Until.findObject(By.text("Archive")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton("Move to…", "Cancel", dev = device)
        assertTrue(
            "tasks moved despite Cancel on BulkMoveDialog",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("blk-1")?.listSyncId == null },
        )

        device.findObject(By.desc("More"))!!.click()
        device.wait(Until.findObject(By.text("Move to…")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Archive")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "both tasks did not move to Archive",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync {
                    TodoE2eHarness.repo.getBySyncId("blk-1")?.listSyncId == "blk-archive" &&
                        TodoE2eHarness.repo.getBySyncId("blk-2")?.listSyncId == "blk-archive"
                }
            },
        )

        // Open Archive: test BulkDateDialog Cancel + Tomorrow reschedule + Complete + Delete with Undo + Close exit.
        TodoE2eHarness.openDrawerView("Archive", "Search Archive", device)
        device.wait(Until.findObject(By.text("Bulk Alpha")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.longClick()
        device.findObject(By.desc("More"))!!.click()
        device.wait(Until.findObject(By.text("Pick a date…")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Cancel")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "dueAt set despite Cancel on BulkDateDialog",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("blk-1")?.dueAt == null },
        )

        // Reschedule Bulk Alpha to Tomorrow via shortcut.
        device.findObject(By.desc("More"))!!.click()
        device.wait(Until.findObject(By.text("Tomorrow")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "bulk reschedule Tomorrow did not persist",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("blk-1")?.dueAt != null }
            },
        )

        // Bulk complete Bulk Alpha.
        device.wait(Until.findObject(By.text("Bulk Alpha")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.longClick()
        device.wait(Until.findObject(By.desc("Check")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "bulk complete did not mark Bulk Alpha done",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("blk-1")?.done == true }
            },
        )

        // Bulk delete Bulk Beta + Undo.
        device.wait(Until.findObject(By.text("Bulk Beta")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.longClick()
        device.wait(Until.findObject(By.desc("Delete")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "bulk delete did not delete Bulk Beta",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("blk-2")?.deleted == true }
            },
        )
        // Wait for the bulk-delete snackbar ("1 task deleted") to replace any still-visible
        // "Task completed" snackbar before tapping Undo so Undo restores Bulk Beta.
        assertNotNull(
            "bulk delete snackbar never appeared",
            TodoE2eHarness.waitFor(By.textContains("deleted"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device),
        )
        TodoE2eHarness.waitFor(By.text("Undo"), TodoE2eHarness.SHORT_TIMEOUT_MS, device)!!.click()
        assertTrue(
            "Undo after bulk delete did not restore Bulk Beta",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("blk-2")?.deleted == false }
            },
        )

        // Enter selection and exit cleanly via Close icon.
        device.wait(Until.findObject(By.text("Bulk Beta")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.longClick()
        assertNotNull(device.wait(Until.findObject(By.text("1 selected")), TodoE2eHarness.SHORT_TIMEOUT_MS))
        device.wait(Until.findObject(By.desc("Close")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Close did not exit bulk selection back to search bar",
            device.wait(Until.findObject(By.text("Search Archive")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }

    private fun pickSortMode(
        device: UiDevice,
        label: String,
    ) {
        val sortBtn = device.wait(Until.findObject(By.desc("Sort")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("Sort button missing", sortBtn)
        sortBtn!!.click()
        val option = device.wait(Until.findObject(By.text(label)), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("Sort option '$label' missing", option)
        option!!.click()
    }

    private fun assertVerticalOrder(
        device: UiDevice,
        first: String,
        second: String,
        third: String,
    ) {
        assertTrue(
            "tasks did not settle in order [$first, $second, $third]",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                val n1 = device.findObject(By.text(first)) ?: return@pollUntil false
                val n2 = device.findObject(By.text(second)) ?: return@pollUntil false
                val n3 = device.findObject(By.text(third)) ?: return@pollUntil false
                n1.visibleBounds.top < n2.visibleBounds.top && n2.visibleBounds.top < n3.visibleBounds.top
            },
        )
    }

    private fun setSearch(
        device: UiDevice,
        query: String,
    ) {
        val search = TodoE2eHarness.findSearchField(device)
        search.click()
        search.setText(query)
    }
}
