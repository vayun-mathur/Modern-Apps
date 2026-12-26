package com.vayunmathur.todo.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E launch tests covering both clean empty startup and seeded tasks/lists startup.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun launch_grantsPermissions_showsEmptyTodoList() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        assertNotNull(
            "empty state title never appeared",
            device.wait(Until.findObject(By.text("No tasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "empty state hint never appeared",
            device.wait(Until.findObject(By.text("Add a task above")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun launch_withSeededTasks_showsOverdueInTodayAndUnscheduledInInbox() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "full-overdue-1",
                title = "Seeded Overdue Task",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "full-inbox-1",
                title = "Seeded Inbox Task",
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )

        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        assertNotNull(
            "Overdue bucket header missing in Today",
            device.wait(Until.findObject(By.text("Overdue")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "seeded overdue task missing in Today",
            device.wait(Until.findObject(By.text("Seeded Overdue Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "unscheduled inbox task should not appear in Today",
            device.findObject(By.text("Seeded Inbox Task")),
        )

        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        assertNotNull(
            "seeded inbox task missing in Inbox",
            device.wait(Until.findObject(By.text("Seeded Inbox Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }
}
