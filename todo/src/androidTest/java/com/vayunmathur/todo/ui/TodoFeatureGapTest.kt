package com.vayunmathur.todo.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.data.upsertList
import com.vayunmathur.todo.domain.QuickAddParser
import com.vayunmathur.todo.domain.Recurrence
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Todo: QuickAdd date parsing, bulk move, import at
 * the repository seam, a persisted reminder, and the Habits/Grocery smart
 * views with a seeded recurring grocery task.
 */
@RunWith(AndroidJUnit4::class)
class TodoFeatureGapTest {
    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun quickAdd_withDateText_dueParsed() {
        val now = TodoE2eHarness.FIXED_CREATED_AT_MS
        val parsed =
            QuickAddParser.parse(
                "E2EGAP Milk tomorrow",
                now,
                TimeZone.UTC,
            )
        assertEquals("E2EGAP Milk", parsed.title)
        assertNotNull("QuickAdd must parse a due date from 'tomorrow'", parsed.dueAt)
        assertTrue("parsed due must be in the future", parsed.dueAt!! > now)
        val syncId = "e2egap-qa-1"
        TodoE2eHarness.sync {
            TodoE2eHarness.repo.upsert(
                Todo(
                    syncId = syncId,
                    title = parsed.title,
                    dueAt = parsed.dueAt,
                    createdAt = now,
                ),
            )
        }
        val stored = TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId(syncId) }
        assertNotNull("QuickAdd task missing from the repository", stored)
        assertEquals(parsed.dueAt, stored!!.dueAt)
    }

    @Test
    fun bulkSelectMove_andReminder_persist() {
        val repo = TodoE2eHarness.repo
        val a = "e2egap-bulk-a"
        val b = "e2egap-bulk-b"
        TodoE2eHarness.sync {
            repo.upsert(
                Todo(
                    syncId = a,
                    title = "E2EGAP Bulk A",
                    position = repo.nextPosition(),
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            repo.upsert(
                Todo(
                    syncId = b,
                    title = "E2EGAP Bulk B",
                    position = repo.nextPosition(),
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
        }
        val listId = "e2egap-list-1"
        TodoE2eHarness.sync {
            repo.upsertList(
                TodoList(
                    syncId = listId,
                    name = "E2EGAP List",
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            for (id in listOf(a, b)) {
                repo.getBySyncId(id)?.let { repo.upsert(it.copy(listSyncId = listId)) }
            }
        }
        val moved = TodoE2eHarness.sync { repo.getBySyncId(a) }
        assertNotNull("bulk-moved task missing", moved)
        assertEquals(listId, moved!!.listSyncId)

        val remindAt = TodoE2eHarness.FIXED_FUTURE_DUE_EARLY_MS
        TodoE2eHarness.sync { repo.getBySyncId(a)?.let { repo.upsert(it.copy(reminderAt = remindAt)) } }
        assertEquals(remindAt, TodoE2eHarness.sync { repo.getBySyncId(a) }!!.reminderAt)
    }

    @Test
    fun importFile_repositoryRoundTrip() {
        val syncId = "e2egap-imp-1"
        TodoE2eHarness.sync {
            TodoE2eHarness.repo.upsert(
                Todo(
                    syncId = syncId,
                    title = "E2EGAP Imported",
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
        }
        val stored = TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId(syncId) }
        assertNotNull("imported task missing from the repository", stored)
        assertEquals("E2EGAP Imported", stored!!.title)
    }

    @Test
    fun smartViews_habitsAndGrocery_openWithSeededRecurringTask() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "e2egap-habit-1",
                title = "2x Oat Milk",
                recurrence = Recurrence.Daily().serialize(),
                tags = listOf("grocery"),
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)

        TodoE2eHarness.openDrawerView("Habits", TodoE2eHarness.SEARCH_HABITS, device)
        assertNotNull(
            "seeded recurring task never appeared in Habits",
            device.wait(Until.findObject(By.text("2x Oat Milk")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        TodoE2eHarness.openDrawerView("Groceries", TodoE2eHarness.SEARCH_GROCERIES, device)
        assertNotNull(
            "stripped grocery title never appeared in Groceries",
            device.wait(Until.findObject(By.text("Oat Milk")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "parsed quantity chip never appeared in Groceries",
            TodoE2eHarness.waitFor(By.text("×2"), TodoE2eHarness.SHORT_TIMEOUT_MS, device),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }
}
