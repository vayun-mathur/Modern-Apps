package com.vayunmathur.todo.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.domain.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device E2E verification for the Habit Completion Heatmap in `TodoView.Habits`
 * and on a recurring task's `TodoDetailScreen`.
 */
@RunWith(AndroidJUnit4::class)
class TodoHabitHeatmapE2eTest {
    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun habitsView_emptyState_hidesHeatmapCard() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Habits", TodoE2eHarness.SEARCH_HABITS, device)
        assertNotNull(
            "empty Habits view must still show empty state",
            TodoE2eHarness.waitFor(By.text("No tasks"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device),
        )
        assertNull(
            "aggregate heatmap card must not appear when there are no recurring habits",
            device.findObject(By.text("Habit activity")),
        )
    }

    @Test
    fun habitsView_andRecurringDetail_renderHeatmapCards() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "e2e-heatmap-habit-1",
                title = "Morning Meditation",
                recurrence = Recurrence.Daily().serialize(),
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "e2e-heatmap-once-1",
                title = "File receipts",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)

        // Aggregate heatmap card at the top of the Habits view.
        TodoE2eHarness.openDrawerView("Habits", TodoE2eHarness.SEARCH_HABITS, device)
        assertNotNull(
            "aggregate Habit activity card never appeared in Habits view",
            device.wait(Until.findObject(By.text("Habit activity")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Less legend label never appeared in Habits heatmap card",
            TodoE2eHarness.waitFor(By.text("Less"), TodoE2eHarness.SHORT_TIMEOUT_MS, device),
        )
        assertNotNull(
            "More legend label never appeared in Habits heatmap card",
            TodoE2eHarness.waitFor(By.text("More"), TodoE2eHarness.SHORT_TIMEOUT_MS, device),
        )

        // Tap the recurring task to open TodoDetailScreen and verify the per-habit heatmap card.
        val habitRow = device.wait(Until.findObject(By.text("Morning Meditation")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("seeded recurring habit row never appeared", habitRow)
        habitRow!!.click()
        assertNotNull(
            "per-habit Habit history card never appeared on recurring task detail",
            device.wait(Until.findObject(By.text("Habit history")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Current streak stat never appeared",
            TodoE2eHarness.waitFor(By.text("Current streak"), TodoE2eHarness.SHORT_TIMEOUT_MS, device),
        )
        assertNotNull(
            "Best streak stat never appeared",
            TodoE2eHarness.waitFor(By.text("Best streak"), TodoE2eHarness.SHORT_TIMEOUT_MS, device),
        )
        assertNotNull(
            "28-day rate stat never appeared",
            TodoE2eHarness.waitFor(By.text("28-day rate"), TodoE2eHarness.SHORT_TIMEOUT_MS, device),
        )

        // Return to Today and confirm a non-recurring task does NOT show the habit heatmap.
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_HABITS, device)
        TodoE2eHarness.openDrawerView("Today", TodoE2eHarness.SEARCH_TODAY, device)
        val onceRow = device.wait(Until.findObject(By.text("File receipts")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("seeded one-time task never appeared in Today", onceRow)
        onceRow!!.click()
        assertNotNull(
            "detail screen never opened for one-time task",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "per-habit heatmap card must not appear for a non-recurring task",
            device.findObject(By.text("Habit history")),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }
}
