package com.vayunmathur.todo.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journeys for todo: search hides the non-match, an edit persists, delete removes the row.
 *
 * Each test creates its own uniquely titled tasks (the pattern of TodoAddTest/NotesSearchTest), so
 * the absence assertions are about the filter/edit/delete effect, not about an empty list. The
 * editor debounces writes, so tests settle before leaving it, and persistence is always asserted
 * from the list after returning — never from the editor's own field.
 */
@RunWith(AndroidJUnit4::class)
class TodoEffectJourneyTest {

    @Test
    fun search_twoTodos_filtersToMatchOnly() {
        val device = launch()
        createTodo(device, ALPHA_TITLE)
        createTodo(device, BETA_TITLE)
        val search = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search field never appeared", search)
        // The scaffold search field is the first EditText on the list screen.
        search!![0].click()
        search[0].setText(QUERY_BETA)
        assertTrue("matching todo never appeared under search",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(BETA_TITLE)) != null })
        assertTrue(
            "non-matching todo is still listed; search did not filter",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(ALPHA_TITLE)) == null },
        )
    }

    @Test
    fun editTitle_reopen_persists() {
        val device = launch()
        createTodo(device, ALPHA_TITLE)
        device.findObject(By.text(ALPHA_TITLE))!!.click()
        assertNotNull("todo editor never reopened",
            device.wait(Until.findObject(By.text(EDITOR_NOTES_LABEL)), CONTENT_TIMEOUT_MS))
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields never appeared", fields)
        fields!![0].click()
        fields[0].setText(EDITED_TITLE)
        Thread.sleep(SAVE_SETTLE_MS)
        device.pressBack()
        assertTrue("edited title never appeared in the list",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(EDITED_TITLE)) != null })
        assertTrue("old title still listed after the edit",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(ALPHA_TITLE)) == null })
    }

    @Test
    fun delete_fromEditor_rowRemoved() {
        val device = launch()
        createTodo(device, DELETE_TITLE)
        device.findObject(By.text(DELETE_TITLE))!!.click()
        assertNotNull("todo editor never reopened",
            device.wait(Until.findObject(By.text(EDITOR_NOTES_LABEL)), CONTENT_TIMEOUT_MS))
        // The editor's delete action (trash action in its top bar / overflow) opens the
        // "Delete task?" confirmation; confirming returns to a list without the row.
        val deleteAction = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        ) ?: device.wait(Until.findObject(By.desc(DELETE_DESCRIPTION)), SHORT_TIMEOUT_MS)
        assertNotNull("delete action never appeared in the todo editor", deleteAction)
        deleteAction!!.click()
        val confirm = device.wait(Until.findObject(By.text(DELETE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete confirmation never appeared", confirm)
        // Confirm only inside the dialog when it has a title; a bare button is the fallback.
        if (device.findObject(By.text(DELETE_DIALOG_TITLE)) != null) {
            clickDialogButton(device, DELETE_DIALOG_TITLE, DELETE_BUTTON, CONTENT_TIMEOUT_MS)
        } else {
            confirm!!.click()
        }
        assertTrue(
            "deleted todo is still listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(DELETE_TITLE)) == null },
        )
    }

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS))
        assertNotNull("todo list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(SEARCH_PLACEHOLDER)), CONTENT_TIMEOUT_MS))
        assertEquals(packageName, device.currentPackageName)
        return device
    }

    private fun createTodo(device: UiDevice, title: String) {
        val fab = device.wait(Until.findObject(By.desc(ADD_DESCRIPTION)), CONTENT_TIMEOUT_MS)
        assertNotNull("create-todo FAB never appeared", fab)
        fab!!.click()
        assertNotNull("todo editor never opened",
            device.wait(Until.findObject(By.text(EDITOR_NOTES_LABEL)), CONTENT_TIMEOUT_MS))
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields never appeared", fields)
        fields!![0].click()
        fields[0].setText(title)
        Thread.sleep(SAVE_SETTLE_MS)
        device.pressBack()
        assertTrue("created todo is not listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(title)) != null })
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }


    private fun clickDialogButton(device: UiDevice, dialogTitle: String, buttonText: String, timeoutMs: Long) {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), timeoutMs)
        assertNotNull("dialog $dialogTitle never appeared", title)
        var node = title!!.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button $buttonText not inside $dialogTitle dialog")
            val match = findTextInTree(current, buttonText)
            if (match != null) { match.click(); return }
            node = current.parent
        }
        throw AssertionError("button $buttonText not inside $dialogTitle dialog")
    }

    private fun findTextInTree(root: UiObject2, text: String): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
    }


    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val SAVE_SETTLE_MS = 1_000L
        private const val DIALOG_PARENT_DEPTH = 8
        private const val SEARCH_PLACEHOLDER = "Search Today"
        private const val EDITOR_NOTES_LABEL = "Notes"
        private const val ADD_DESCRIPTION = "Add"
        private const val DELETE_DESCRIPTION = "Delete"
        private const val DELETE_BUTTON = "Delete"
        private const val DELETE_DIALOG_TITLE = "Delete task?"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val ALPHA_TITLE = "Journey Effect Alpha"
        private const val BETA_TITLE = "Journey Effect Beta"
        private const val EDITED_TITLE = "Journey Effect Edited"
        private const val DELETE_TITLE = "Journey Effect Delete Me"
        private const val QUERY_BETA = "Beta"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

    }
}
