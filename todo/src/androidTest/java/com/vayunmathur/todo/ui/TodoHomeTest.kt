package com.vayunmathur.todo.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Home screen journeys: search input persistence and all three empty states
 * (No tasks, No matching tasks, All done!).
 */
@RunWith(AndroidJUnit4::class)
class TodoHomeTest {

    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun searchField_typeQuery_queryStaysVisible() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        val fields = device.wait(Until.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        val searchField = fields?.firstOrNull()
        assertNotNull("list search field never appeared", searchField)
        searchField!!.click()
        searchField.setText(QUERY)
        assertNotNull(
            "typed query never appeared in the search field",
            device.wait(Until.findObject(By.text(QUERY)), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun emptyStates_nothingNoSearchMatchesAndAllDone() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        // 1. Empty view state.
        assertNotNull(
            "No tasks empty state missing",
            device.wait(Until.findObject(By.text("No tasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Add a task above hint missing",
            device.wait(Until.findObject(By.text("Add a task above")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        // 2. Empty search state.
        val fields = device.wait(Until.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("search field missing", fields)
        fields!![0].click()
        fields[0].setText("zzzz-no-match")
        assertNotNull(
            "No matching tasks empty state missing",
            device.wait(Until.findObject(By.text("No matching tasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val clear = device.wait(Until.findObject(By.desc("Close")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("search clear button missing", clear)
        clear!!.click()
        assertTrue(
            "clearing search did not restore empty view",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text("No tasks")) != null
            },
        )

        // 3. All done state: seed one overdue task and complete it via row checkbox.
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "home-all-done-1",
                title = "Single Today Task",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        assertNotNull(
            "seeded task never appeared",
            device.wait(Until.findObject(By.text("Single Today Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val checkbox = device.wait(Until.findObject(By.desc("Mark done")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("row checkbox missing", checkbox)
        checkbox!!.click()

        assertNotNull(
            "All done! empty state never appeared",
            device.wait(Until.findObject(By.text("All done!")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Completed (1) section never appeared",
            device.wait(Until.findObject(By.text("Completed (1)")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }

    private companion object {
        private const val QUERY = "hello"
    }
}
