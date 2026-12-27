package com.vayunmathur.todo.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.domain.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for all TodoDetailScreen features: subtasks, due date & time sheets/pickers,
 * priority levels, recurrence (presets, custom, Habits roll-forward & streak), reminders,
 * tags, time estimates, hide-until (startAt), and waiting-on (blockedBy).
 */
@RunWith(AndroidJUnit4::class)
class TodoEditorFeaturesE2eTest {
    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun subtasks_addToggleAndDelete_updatesProgressAndRepository() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "ed-sub-parent",
                title = "Parent With Subtasks",
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        device.wait(Until.findObject(By.text("Parent With Subtasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "editor never opened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Scroll to Subtasks section and add two subtasks.
        assertNotNull(
            "Add subtask field missing",
            TodoE2eHarness.scrollDownUntilFound(By.text("Add subtask"), device),
        )
        val addFields1 = device.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS))
        assertTrue("expected subtask EditText", addFields1.isNotEmpty())
        addFields1.last().setText("Sub Alpha")
        val addBtn = device.wait(Until.findObject(By.desc("Add")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("Add subtask button missing", addBtn)
        addBtn!!.click()
        assertNotNull(
            "Sub Alpha never appeared",
            device.wait(Until.findObject(By.text("Sub Alpha")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        assertNotNull(
            "Add subtask field missing for second item",
            TodoE2eHarness.scrollDownUntilFound(By.text("Add subtask"), device),
        )
        val addFields2 = device.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS))
        assertTrue("expected subtask EditText for second item", addFields2.isNotEmpty())
        addFields2.last().setText("Sub Beta")
        device.wait(Until.findObject(By.desc("Add")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Sub Beta never appeared",
            device.wait(Until.findObject(By.text("Sub Beta")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Toggle Sub Alpha complete via the checkbox vertically aligned with its row.
        val subAlphaNode = TodoE2eHarness.waitFor(By.text("Sub Alpha"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device)
        assertNotNull("Sub Alpha node missing", subAlphaNode)
        val alphaY = subAlphaNode!!.visibleBounds.centerY()
        val subAlphaCheckbox =
            device
                .findObjects(By.desc("Mark done"))
                .orEmpty()
                .minByOrNull { kotlin.math.abs(it.visibleBounds.centerY() - alphaY) }
        assertNotNull("Sub Alpha checkbox missing", subAlphaCheckbox)
        subAlphaCheckbox!!.click()
        assertTrue(
            "Sub Alpha completion did not persist",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync {
                    TodoE2eHarness.repo
                        .getSubtasks("ed-sub-parent")
                        .firstOrNull { it.title == "Sub Alpha" }
                        ?.done ==
                        true
                }
            },
        )

        // Back to list: row meta shows 1/2 subtask progress.
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)
        assertNotNull(
            "1/2 subtask progress missing on list row",
            device.wait(Until.findObject(By.text("1/2")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Reopen and delete Sub Beta via its row Close icon.
        device.findObject(By.text("Parent With Subtasks"))!!.click()
        assertNotNull(
            "editor never reopened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val subBetaNode = TodoE2eHarness.scrollDownUntilFound(By.text("Sub Beta"), device)
        assertNotNull("Sub Beta missing on reopen", subBetaNode)
        val betaY = subBetaNode!!.visibleBounds.centerY()
        val closeBtn =
            device
                .findObjects(By.desc("Close"))
                .orEmpty()
                .minByOrNull { kotlin.math.abs(it.visibleBounds.centerY() - betaY) }
        assertNotNull("Sub Beta delete button missing", closeBtn)
        closeBtn!!.click()
        assertTrue(
            "Sub Beta was not deleted",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getSubtasks("ed-sub-parent").size == 1 }
            },
        )

        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)
        assertNotNull(
            "1/1 subtask progress missing after deleting second subtask",
            TodoE2eHarness.waitFor(By.text("1/1"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device),
        )
    }

    @Test
    fun dueDate_shortcutsDatePickerTimePickerAndAllDay() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "ed-due-1",
                title = "Schedule Target",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        device.wait(Until.findObject(By.text("Schedule Target")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "editor never opened",
            device.wait(Until.findObject(By.text("Due date")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Shortcuts: Tomorrow -> Next week -> No date.
        device.findObject(By.text("Due date"))!!.click()
        device.wait(Until.findObject(By.text("Tomorrow")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Tomorrow chip not applied",
            device.wait(Until.findObject(By.text("Tomorrow")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        device.findObject(By.text("Tomorrow"))!!.click()
        device.wait(Until.findObject(By.text("No date")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Due date chip not cleared by No date",
            device.wait(Until.findObject(By.text("Due date")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Date picker Cancel keeps dueAt null.
        device.findObject(By.text("Due date"))!!.click()
        device.wait(Until.findObject(By.text("Pick a date…")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        val cancelDate = device.wait(Until.findObject(By.text("Cancel")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("DatePicker Cancel button missing", cancelDate)
        cancelDate!!.click()
        // Dismiss the underlying sheet.
        device.pressBack()
        assertNotNull(
            "Due date chip should remain unset after DatePicker Cancel",
            device.wait(Until.findObject(By.text("Due date")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Set Today shortcut, then confirm via Pick a date OK, then Add time Cancel & OK, then All day.
        device.findObject(By.text("Due date"))!!.click()
        device.wait(Until.findObject(By.text("Today")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Today chip not applied",
            device.wait(Until.findObject(By.text("Today")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        device.findObject(By.text("Today"))!!.click()
        device.wait(Until.findObject(By.text("Pick a date…")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        val okDate = device.wait(Until.findObject(By.text("OK")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("DatePicker OK button missing", okDate)
        okDate!!.click()
        assertTrue(
            "dueAt not persisted after DatePicker OK",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("ed-due-1")?.dueAt != null }
            },
        )

        // Add time -> Cancel keeps all-day.
        device.wait(Until.findObject(By.text("Today")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Add time")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Cancel")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "dueAllDay changed on TimePicker Cancel",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("ed-due-1")?.dueAllDay == true },
        )

        // Add time -> OK turns off all-day.
        device.wait(Until.findObject(By.text("Add time")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("OK")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "dueAllDay did not flip to false after TimePicker OK",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("ed-due-1")?.dueAllDay == false }
            },
        )

        // Reopen due chip and tap All day to clear time.
        device.wait(Until.findObject(By.textStartsWith("Today ")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Change time row missing for timed task",
            device.wait(Until.findObject(By.text("Change time")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text("All day")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "All day did not restore dueAllDay = true",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("ed-due-1")?.dueAllDay == true }
            },
        )
    }

    @Test
    fun priority_selectAndClear_reflectsInPrioritySmartView() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "ed-prio-1",
                title = "Priority Target",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        device.wait(Until.findObject(By.text("Priority Target")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()

        device.wait(Until.findObject(By.text("Priority")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Priority 1")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Priority 1 chip missing after selection",
            device.wait(Until.findObject(By.text("Priority 1")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_INBOX, device)

        // Appears in Priority smart view.
        TodoE2eHarness.openDrawerView("Priority", TodoE2eHarness.SEARCH_PRIORITY, device)
        val row = device.wait(Until.findObject(By.text("Priority Target")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("task missing from Priority smart view", row)

        // Reopen and clear to No priority.
        row!!.click()
        device.wait(Until.findObject(By.text("Priority 1")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("No priority")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Priority chip did not reset to Priority",
            device.wait(Until.findObject(By.text("Priority")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_PRIORITY, device)
        assertNotNull(
            "Priority view should be empty after clearing priority",
            device.wait(Until.findObject(By.text("No tasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
    }

    @Test
    fun recurrence_presetsCustomAndHabitsRollForwardWithStreak() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "ed-rec-1",
                title = "Morning Stretch",
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        device.wait(Until.findObject(By.text("Morning Stretch")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()

        // Toggle Repeating -> Every day appears.
        device.wait(Until.findObject(By.text("Repeating")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        val everyDay = device.wait(Until.findObject(By.text("Every day")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("Every day chip never appeared", everyDay)

        // Preset: Every weekday.
        everyDay!!.click()
        assertNotNull(
            "RecurrenceSheet never opened",
            device.wait(Until.findObject(By.text("How often?")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text("Every weekday")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        val weekdayChip =
            device.wait(
                Until.findObject(By.textStartsWith("Weekly on")),
                TodoE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("weekday recurrence chip missing", weekdayChip)

        // Custom recurrence: 3 days after completion.
        weekdayChip!!.click()
        device.wait(Until.findObject(By.text("Custom…")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Custom recurrence editor never appeared",
            device.wait(Until.findObject(By.text("Every")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val intervalField =
            device.wait(
                Until.findObject(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)),
                TodoE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("custom interval field missing", intervalField)
        intervalField!!.setText("3")
        device.wait(Until.findObject(By.text("days")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Count from completion")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Done")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "custom recurrence label missing",
            device.wait(Until.findObject(By.text("3 days after completion")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Switch back to One-time, then Repeating (Daily) and save.
        device.findObject(By.text("One-time"))!!.click()
        assertTrue(
            "recurrence was not cleared by One-time",
            TodoE2eHarness.pollUntil(TodoE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text("3 days after completion")) == null
            },
        )
        device.findObject(By.text("Repeating"))!!.click()
        assertNotNull(
            "Every day chip missing after re-enabling Repeating",
            device.wait(Until.findObject(By.text("Every day")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_INBOX, device)

        // Open Habits smart view, complete the daily habit, verify roll-forward + 1 day streak.
        TodoE2eHarness.openDrawerView("Habits", TodoE2eHarness.SEARCH_HABITS, device)
        assertNotNull(
            "Morning Stretch missing in Habits view",
            device.wait(Until.findObject(By.text("Morning Stretch")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.desc("Mark done")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "1 day streak meta never appeared after completing habit",
            device.wait(Until.findObject(By.text("1 day streak")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val rolled = TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("ed-rec-1") }
        assertNotNull(rolled)
        assertFalse("repeating habit should stay open after rolling forward", rolled!!.done)
        assertEquals(Recurrence.Daily().serialize(), rolled.recurrence)
    }

    @Test
    fun reminder_setPresetAndClear() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "ed-rem-1",
                title = "Reminder Target",
                dueAt = TodoE2eHarness.FIXED_FUTURE_DUE_EARLY_MS,
                dueAllDay = true,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        device.wait(Until.findObject(By.text("Reminder Target")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()

        device.wait(Until.findObject(By.text("Remind me")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        val onTheDay =
            device.wait(
                Until.findObject(By.textStartsWith("On the day at")),
                TodoE2eHarness.CONTENT_TIMEOUT_MS,
            )
        assertNotNull("On the day reminder option missing", onTheDay)
        onTheDay!!.click()
        assertTrue(
            "reminderAt did not persist",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("ed-rem-1")?.reminderAt != null }
            },
        )

        // Tap the reminder chip (contains the formatted 2099-06-15 time) and clear via "No reminder".
        val setChip =
            device.wait(Until.findObject(By.textStartsWith("Jun 15 ")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.textContains(":00")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("set reminder chip missing", setChip)
        setChip!!.click()
        device.wait(Until.findObject(By.text("No reminder")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Remind me chip did not reset after clearing reminder",
            device.wait(Until.findObject(By.text("Remind me")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "reminderAt was not cleared in repository",
            TodoE2eHarness.pollUntil(TodoE2eHarness.CONTENT_TIMEOUT_MS) {
                TodoE2eHarness.sync { TodoE2eHarness.repo.getBySyncId("ed-rem-1")?.reminderAt == null }
            },
        )
    }

    @Test
    fun organizeAndDetails_tagsEstimateStartDateAndBlockedBy() {
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = "ed-det-main",
                title = "Detailed Task",
                startAt = TodoE2eHarness.FIXED_FUTURE_DUE_LATE_MS,
                position = 1.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
            Todo(
                syncId = "ed-det-blocker",
                title = "Blocker Task",
                position = 2.0,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        // Deferred task (future startAt) is hidden from Inbox, visible in All tasks.
        TodoE2eHarness.openDrawerView("Inbox", TodoE2eHarness.SEARCH_INBOX, device)
        assertNull("deferred task must be hidden from Inbox", device.findObject(By.text("Detailed Task")))

        TodoE2eHarness.openDrawerView("All tasks", TodoE2eHarness.SEARCH_ALL, device)
        device.wait(Until.findObject(By.text("Detailed Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "editor never opened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // 1. Tags dialog Cancel then Done with new tag.
        device.wait(Until.findObject(By.text("Tags")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        TodoE2eHarness.clickDialogButton("Tags", "Cancel", dev = device)
        assertNotNull(
            "Tags chip changed after Cancel",
            device.wait(Until.findObject(By.text("Tags")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        device.findObject(By.text("Tags"))!!.click()
        assertNotNull(
            "Add a tag input missing",
            device.wait(Until.findObject(By.text("Add a tag")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val tagField =
            device.wait(
                Until.findObject(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)),
                TodoE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Tag dialog EditText missing", tagField)
        tagField!!.setText("focus")
        TodoE2eHarness.clickDialogButton("Tags", "Done", dev = device)
        assertNotNull(
            "#focus tag chip missing",
            device.wait(Until.findObject(By.text("#focus")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // 2. Time estimate: pick 30 min then clear to No estimate.
        device.wait(Until.findObject(By.text("Time estimate")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("30 min")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "30 min chip missing",
            device.wait(Until.findObject(By.text("30 min")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("30 min"))!!.click()
        device.wait(Until.findObject(By.text("No estimate")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Time estimate did not reset",
            device.wait(Until.findObject(By.text("Time estimate")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        // 3. Hide until (startAt): Cancel keeps it hidden, Show it now clears startAt.
        val hiddenChip =
            device.wait(
                Until.findObject(By.textStartsWith("Hidden until")),
                TodoE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Hidden until chip missing", hiddenChip)
        hiddenChip!!.click()
        TodoE2eHarness.clickDialogButton("Hide until", "Cancel", dev = device)
        assertNotNull(
            "Hidden until chip should remain after Cancel",
            device.wait(Until.findObject(By.textStartsWith("Hidden until")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        device.findObject(By.textStartsWith("Hidden until"))!!.click()
        device.wait(Until.findObject(By.text("Show it now")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Hide until chip did not reset after Show it now",
            device.wait(Until.findObject(By.text("Hide until")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        // 4. Waiting on (blockedBy): Cancel then select Blocker Task -> Done.
        device.wait(Until.findObject(By.text("Waiting on…")), TodoE2eHarness.SHORT_TIMEOUT_MS)!!.click()
        TodoE2eHarness.clickDialogButton("Waiting on…", "Cancel", dev = device)
        assertNotNull(
            "Waiting on… should remain unchanged after Cancel",
            device.wait(Until.findObject(By.text("Waiting on…")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("Waiting on…"))!!.click()
        device.wait(Until.findObject(By.text("Blocker Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS)!!.click()
        TodoE2eHarness.clickDialogButton("Waiting on…", "Done", dev = device)
        assertNotNull(
            "Waiting on 1 task chip missing",
            device.wait(Until.findObject(By.text("Waiting on 1 task")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_ALL, device)
        assertNotNull(
            "Blocked label missing on blocked task row",
            device.wait(Until.findObject(By.text("Blocked")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        // Tag view now exists in drawer and filters to Detailed Task.
        TodoE2eHarness.openDrawerView("focus", "Search #focus", device)
        assertNotNull(
            "tagged task missing in #focus view",
            device.wait(Until.findObject(By.text("Detailed Task")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
    }
}
