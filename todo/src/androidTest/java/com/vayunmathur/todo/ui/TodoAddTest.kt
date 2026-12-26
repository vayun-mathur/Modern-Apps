package com.vayunmathur.todo.ui

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.MainActivity
import com.vayunmathur.todo.platform.IntentRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Task creation journeys: FAB editor create (with notes and blank discard),
 * inline QuickAddBar with natural-language tokens, QuickAddSheet intent,
 * and multi-line paste confirmation (Add as one task + Add N tasks).
 */
@RunWith(AndroidJUnit4::class)
class TodoAddTest {

    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    @Test
    fun fabCreate_typeTitleAndNotes_backToList_showsTodo() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        val fab = device.wait(Until.findObject(By.desc("Add")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("create-todo FAB never appeared", fab)
        fab!!.click()
        assertNotNull(
            "todo editor never opened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "task-type toggle never appeared in the editor",
            device.wait(Until.findObject(By.text("Repeating")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        val fields = device.wait(Until.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS)), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields never appeared", fields)
        fields!![0].click()
        fields[0].setText(TASK_TITLE)
        if (fields.size > 1) {
            fields[1].click()
            fields[1].setText(TASK_NOTES)
        }
        SystemClock.sleep(TodoE2eHarness.SAVE_SETTLE_MS)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)

        assertNotNull(
            "created todo is not listed",
            device.wait(Until.findObject(By.text(TASK_TITLE)), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "created todo notes preview not shown",
            device.wait(Until.findObject(By.text(TASK_NOTES)), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(TodoE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun fabCreate_blankTitle_discardedOnBack() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        val fab = device.wait(Until.findObject(By.desc("Add")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("create-todo FAB never appeared", fab)
        fab!!.click()
        assertNotNull(
            "todo editor never opened",
            device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)
        assertNotNull(
            "empty state should remain when blank task is discarded",
            device.wait(Until.findObject(By.text("No tasks")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "blank task should not be persisted",
            TodoE2eHarness.sync { TodoE2eHarness.repo.getAll().isEmpty() },
        )
    }

    @Test
    fun quickAddBar_inlineWithTokens_createsTaskWithTagAndPriority() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        val quickAddHint = device.wait(Until.findObject(By.text("Add a task")), TodoE2eHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("QuickAddBar placeholder missing", quickAddHint)
        quickAddHint!!.click()
        val fields = device.findObjects(By.clazz(TodoE2eHarness.EDIT_TEXT_CLASS))
        assertTrue("expected search + quick-add fields", fields.size >= 2)
        fields[1].setText("Buy apples !1 #fruit")

        // Parsed preview chips appear under the bar before submission.
        assertNotNull(
            "parsed priority chip missing",
            device.wait(Until.findObject(By.text("Priority 1")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "parsed tag chip missing",
            device.wait(Until.findObject(By.text("#fruit")), TodoE2eHarness.SHORT_TIMEOUT_MS),
        )

        val submit = device.wait(Until.findObject(By.desc("Add task")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("QuickAdd submit button missing", submit)
        submit!!.click()

        assertNotNull(
            "quick-added task never appeared in list",
            device.wait(Until.findObject(By.text("Buy apples")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val stored = TodoE2eHarness.sync {
            TodoE2eHarness.repo.getAll().firstOrNull { it.title == "Buy apples" }
        }
        assertNotNull("quick-added task not persisted", stored)
        assertEquals(1, stored!!.priority)
        assertEquals(listOf("fruit"), stored.tags)
    }

    @Test
    fun quickAddSheet_multiLinePaste_addAsOneAndAddMultiple() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        val context = TodoE2eHarness.context

        // First trigger multi-line QuickAddSheet and pick "Add as one task".
        val pasteIntent1 = Intent(context, MainActivity::class.java)
            .setAction(IntentRouter.ACTION_QUICK_ADD)
            .putExtra(Intent.EXTRA_TEXT, "Joined Part One\nJoined Part Two")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(pasteIntent1)
        assertNotNull(
            "multi-line paste confirmation never appeared",
            device.wait(Until.findObject(By.text("Add several tasks?")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton("Add several tasks?", "Add as one task", dev = device)
        assertNotNull(
            "joined text never populated quick-add input",
            device.wait(Until.findObject(By.text("Joined Part One Joined Part Two")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        val submit = device.wait(Until.findObject(By.desc("Add task")), TodoE2eHarness.SHORT_TIMEOUT_MS)
        assertNotNull("QuickAddSheet submit button missing", submit)
        submit!!.click()
        assertNotNull(
            "joined single task never appeared in list",
            device.wait(Until.findObject(By.text("Joined Part One Joined Part Two")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Second trigger multi-line QuickAddSheet and pick "Add 2 tasks".
        val pasteIntent2 = Intent(context, MainActivity::class.java)
            .setAction(IntentRouter.ACTION_QUICK_ADD)
            .putExtra(Intent.EXTRA_TEXT, "Split Task One\nSplit Task Two")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(pasteIntent2)
        assertNotNull(
            "second multi-line paste confirmation never appeared",
            device.wait(Until.findObject(By.text("Add several tasks?")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        TodoE2eHarness.clickDialogButton("Add several tasks?", "Add 2 tasks", dev = device)
        assertNotNull(
            "Split Task One never appeared",
            device.wait(Until.findObject(By.text("Split Task One")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Split Task Two never appeared",
            device.wait(Until.findObject(By.text("Split Task Two")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
    }

    private companion object {
        private const val TASK_TITLE = "Journey Todo Alpha"
        private const val TASK_NOTES = "Alpha journey notes"
    }
}
