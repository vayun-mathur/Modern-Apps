package com.vayunmathur.notes.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end journeys for #1027 DeleteNoteDialog:
 * - Editor delete: Cancel keeps the note intact; Confirm deletes it and pops to list.
 * - Multi-select list delete (single & multiple): Cancel keeps notes intact; Confirm deletes all selected.
 */
@RunWith(AndroidJUnit4::class)
class NotesDeleteTest {

    @Test
    fun deleteNote_multiSelect_cancelKeeps_confirmDeletes() {
        val device = launchList()
        createNote(device, MULTI_NOTE_ONE, "$MULTI_NOTE_ONE body text")
        createNote(device, MULTI_NOTE_TWO, "$MULTI_NOTE_TWO body text")

        // Single multi-select: Cancel in DeleteNoteDialog keeps the note intact.
        val row1 = device.wait(Until.findObject(By.text(MULTI_NOTE_ONE)), CONTENT_TIMEOUT_MS)
        assertNotNull("first note is not listed", row1)
        row1!!.longClick()
        val deleteBtn = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("multi-select delete never appeared", deleteBtn)
        deleteBtn!!.click()

        assertNotNull(
            "delete confirmation dialog never appeared",
            device.wait(Until.findObject(By.text(DELETE_CONFIRM_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "named delete confirmation message missing",
            device.wait(
                Until.findObject(By.text("\"$MULTI_NOTE_ONE\" will be permanently deleted.")),
                SHORT_TIMEOUT_MS,
            ),
        )
        val cancelBtn = device.wait(Until.findObject(By.text(CANCEL_LABEL)), SHORT_TIMEOUT_MS)
        assertNotNull("delete cancel button never appeared", cancelBtn)
        cancelBtn!!.click()
        assertTrue(
            "cancelled note must remain listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(MULTI_NOTE_ONE)) != null },
        )

        // Select second note too -> multi-delete dialog says "Delete 2 notes?" -> Confirm deletes both.
        val row2 = device.wait(Until.findObject(By.text(MULTI_NOTE_TWO)), CONTENT_TIMEOUT_MS)
        assertNotNull("second note is not listed", row2)
        row2!!.click()
        assertNotNull(
            "selection count should show 2",
            device.wait(Until.findObject(By.text("2")), SHORT_TIMEOUT_MS),
        )
        val multiDeleteBtn = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("multi-select delete button missing for 2 notes", multiDeleteBtn)
        multiDeleteBtn!!.click()

        assertNotNull(
            "plural delete confirmation title missing",
            device.wait(Until.findObject(By.text("Delete 2 notes?")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "plural delete confirmation message missing",
            device.wait(
                Until.findObject(By.text("These 2 notes will be permanently deleted.")),
                SHORT_TIMEOUT_MS,
            ),
        )
        val confirmDelete = device.wait(Until.findObject(By.text(DELETE_DESCRIPTION)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete confirm button never appeared", confirmDelete)
        confirmDelete!!.click()

        assertTrue(
            "first deleted note is still listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(MULTI_NOTE_ONE)) == null },
        )
        assertTrue(
            "second deleted note is still listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(MULTI_NOTE_TWO)) == null },
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun deleteNote_fromEditor_cancelKeeps_confirmDeletes() {
        val device = launchList()
        createNote(device, EDITOR_DELETE_TITLE, EDITOR_DELETE_BODY)

        // Open the note in editor and tap top-bar Delete -> Cancel must keep us in editor and keep note.
        device.wait(Until.findObject(By.text(EDITOR_DELETE_TITLE)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "editor did not reopen saved note",
            device.wait(Until.findObject(By.text(EDITOR_DELETE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val editorDelete = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("editor Delete button never appeared", editorDelete)
        editorDelete!!.click()

        assertNotNull(
            "editor DeleteNoteDialog never appeared",
            device.wait(Until.findObject(By.text(DELETE_CONFIRM_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "editor delete dialog must name the note",
            device.wait(
                Until.findObject(By.text("\"$EDITOR_DELETE_TITLE\" will be permanently deleted.")),
                SHORT_TIMEOUT_MS,
            ),
        )
        device.wait(Until.findObject(By.text(CANCEL_LABEL)), SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "dialog should dismiss after Cancel",
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(DELETE_CONFIRM_TITLE)) == null },
        )

        // Back out to list and verify the note is still intact.
        device.pressBack()
        assertNotNull(
            "note vanished even though delete was cancelled",
            device.wait(Until.findObject(By.text(EDITOR_DELETE_TITLE)), CONTENT_TIMEOUT_MS),
        )

        // Reopen and confirm delete -> note disappears and editor pops back to list.
        device.findObject(By.text(EDITOR_DELETE_TITLE))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(EDITOR_DELETE_TITLE)), CONTENT_TIMEOUT_MS))
        device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        )!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(DELETE_CONFIRM_TITLE)), CONTENT_TIMEOUT_MS))
        device.wait(Until.findObject(By.text(DELETE_DESCRIPTION)), CONTENT_TIMEOUT_MS)!!.click()

        assertNotNull(
            "should return to notes list after confirming editor delete",
            device.wait(Until.findObject(By.text(SEARCH_PLACEHOLDER)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "confirmed-deleted note is still listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(EDITOR_DELETE_TITLE)) == null },
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchList(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "notes list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(SEARCH_PLACEHOLDER)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private fun createNote(device: UiDevice, title: String, body: String) {
        val add = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(ADD_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        )
        assertNotNull("add button never appeared", add)
        add!!.click()
        assertNotNull(
            "note editor never opened",
            device.wait(Until.findObject(By.text(EDITOR_TITLE_HINT)), CONTENT_TIMEOUT_MS),
        )
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields never appeared", fields)
        fields!![0].click()
        fields[0].setText(title)
        if (fields.size > 1) {
            fields[1].click()
            fields[1].setText(body)
        }
        Thread.sleep(SAVE_SETTLE_MS)
        device.pressBack()
        assertNotNull(
            "created note is not listed",
            device.wait(Until.findObject(By.text(title)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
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
        private const val SAVE_SETTLE_MS = 800L
        private const val SEARCH_PLACEHOLDER = "Search"
        private const val EDITOR_TITLE_HINT = "Title"
        private const val ADD_DESCRIPTION = "Add"
        private const val DELETE_DESCRIPTION = "Delete"
        private const val CANCEL_LABEL = "Cancel"
        private const val DELETE_CONFIRM_TITLE = "Delete note?"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val MULTI_NOTE_ONE = "Journey Delete One"
        private const val MULTI_NOTE_TWO = "Journey Delete Two"
        private const val EDITOR_DELETE_TITLE = "Journey Editor Delete"
        private const val EDITOR_DELETE_BODY = "Editor delete body content"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
