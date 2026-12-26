package com.vayunmathur.todo.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.domain.SortMode
import com.vayunmathur.todo.domain.TodoView
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for SettingsScreen: Open on launch (and relaunch effect), Default sort,
 * Show completed tasks (and list visibility effect), Daily summary + Summary time picker
 * (Cancel & OK), Sync/Data rows, and Reset defaults confirmation (Cancel & Confirm).
 */
@RunWith(AndroidJUnit4::class)
class TodoSettingsE2eTest {

    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun settings_showCompletedToggleHidesAndRestoresCompletedSection() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "set-done-1",
                title = "Already Finished",
                done = true,
                completedAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        assertNotNull(
            "Completed (1) should be shown by default",
            device.wait(Until.findObject(By.text("Completed (1)")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Turn Show completed tasks OFF.
        TodoE2eHarness.openSettings(device)
        device.wait(Until.findObject(By.text("Show completed tasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "showCompleted setting did not flip to false",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.settings.showCompleted.first() } == false
            },
        )
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_INBOX, device)
        assertTrue(
            "Completed section should be hidden when Show completed tasks is off",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.textStartsWith("Completed (")) == null
            },
        )

        // Turn Show completed tasks back ON.
        TodoE2eHarness.openSettings(device)
        device.wait(Until.findObject(By.text("Show completed tasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "showCompleted setting did not flip back to true",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.settings.showCompleted.first() } == true
            },
        )
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_INBOX, device)
        assertNotNull(
            "Completed (1) did not return after turning Show completed tasks back on",
            device.wait(Until.findObject(By.text("Completed (1)")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
    }

    @Test
    fun settings_defaultViewDefaultSortDigestAndResetDefaultsCancelAndConfirm() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openSettings(device)

        // 1. Change Open on launch -> Inbox.
        device.wait(Until.findObject(By.text("Open on launch")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Inbox")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "defaultView did not persist as Inbox",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.settings.defaultView.first() } == TodoView.Inbox
            },
        )

        // 2. Change Default sort -> Name.
        device.wait(Until.findObject(By.text("Default sort")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Name")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "defaultSort did not persist as TITLE",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.settings.defaultSort.first() } == SortMode.TITLE
            },
        )

        // 3. Toggle Daily summary ON, test Summary time picker Cancel and OK.
        val digestRow = TodoE2eHarness.scrollDownUntilFound(By.text("Daily summary"), device)
        assertNotNull("Daily summary row missing", digestRow)
        digestRow!!.click()
        assertTrue(
            "digestEnabled did not flip to true",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.settings.digestEnabled.first() } == true
            },
        )
        val summaryTime = TodoE2eHarness.scrollDownUntilFound(By.text("Summary time"), device)
        assertNotNull("Summary time row missing", summaryTime)
        summaryTime!!.click()
        device.wait(Until.findObject(By.text("Cancel")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Summary time")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("OK")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()

        // 4. Verify Sync and Data rows render.
        assertNotNull(
            "Calendar mirror row missing",
            TodoE2eHarness.scrollDownUntilFound(By.text("Show tasks in calendar"), device),
        )
        assertNotNull(
            "EverySync row missing",
            TodoE2eHarness.scrollDownUntilFound(By.text("EverySync"), device),
        )
        assertNotNull(
            "Import tasks row missing",
            TodoE2eHarness.scrollDownUntilFound(By.text("Import tasks"), device),
        )
        assertNotNull(
            "Export as todo.txt row missing",
            TodoE2eHarness.scrollDownUntilFound(By.text("Export as todo.txt"), device),
        )
        assertNotNull(
            "Export as CSV row missing",
            TodoE2eHarness.scrollDownUntilFound(By.text("Export as CSV"), device),
        )
        assertNotNull(
            "Export as iCalendar row missing",
            TodoE2eHarness.scrollDownUntilFound(By.text("Export as iCalendar"), device),
        )

        // 5. Relaunch proves Open on launch = Inbox actually takes effect.
        TodoE2eHarness.launch(TodoE2eHarness.SEARCH_INBOX)

        // 6. Reopen Settings and verify Reset defaults dialog Cancel then Confirm.
        TodoE2eHarness.openSettings(device)
        val resetRow = TodoE2eHarness.scrollDownUntilFound(By.text("Reset"), device)
        assertNotNull("Reset row missing", resetRow)
        resetRow!!.click()
        assertNotNull(
            "Reset confirmation message missing",
            device.wait(Until.findObject(By.text("Restore all default settings?")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton("Restore all default settings?", "Cancel", dev = device)
        assertEquals(
            "defaultView must remain Inbox after Reset Cancel",
            TodoView.Inbox,
            TodoE2eHarness.sync { TodoE2eHarness.settings.defaultView.first() },
        )

        // Confirm Reset -> restores all defaults.
        TodoE2eHarness.scrollDownUntilFound(By.text("Reset"), device)!!.click()
        assertNotNull(
            "Reset confirmation dialog did not reopen",
            device.wait(Until.findObject(By.text("Restore all default settings?")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton("Restore all default settings?", "Reset", dev = device)
        assertTrue(
            "Reset did not restore defaultView=Today, defaultSort=MANUAL, digestEnabled=false",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync {
                    TodoE2eHarness.settings.defaultView.first() == TodoView.Today &&
                        TodoE2eHarness.settings.defaultSort.first() == SortMode.MANUAL &&
                        TodoE2eHarness.settings.showCompleted.first() &&
                        !TodoE2eHarness.settings.digestEnabled.first()
                }
            },
        )
        assertFalse(TodoE2eHarness.sync { TodoE2eHarness.settings.digestEnabled.first() })
    }
}
