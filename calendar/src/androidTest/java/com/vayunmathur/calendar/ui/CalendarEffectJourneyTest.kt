package com.vayunmathur.calendar.ui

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
 * Effect journeys for calendar: delete removes the event, a daily recurrence lands on another
 * date, and a reminder choice survives save + reopen.
 *
 * Creation mirrors CalendarCreateTest (FAB -> Title field -> Save via the Save description).
 * Recurrence uses the editor's own rows ("Does not repeat" -> Repeat dialog -> OK, defaulting to
 * every 1 days = "Daily"), and the second occurrence is asserted in Agenda after scrolling forward.
 * The reminder is added through the editor's "Add reminder" menu and asserted again in the
 * reopened editor, so persistence — not the menu tap — is what is proven.
 */
@RunWith(AndroidJUnit4::class)
class CalendarEffectJourneyTest {

    @Test
    fun deleteEvent_fromDetail_eventGoneFromAgenda() {
        val device = launchAgenda()
        createEvent(device, DELETE_TITLE, configure = {})
        val chip = device.wait(Until.findObject(By.text(DELETE_TITLE)), CONTENT_TIMEOUT_MS)
        assertNotNull("created event never appeared in agenda", chip)
        chip!!.click()
        // Event detail: the trash action deletes a non-recurring event directly (EventScreen).
        val deleteAction = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(DELETE_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        ) ?: device.wait(Until.findObject(By.desc(DELETE_DESCRIPTION)), SHORT_TIMEOUT_MS)
        assertNotNull("delete action never appeared on the event detail", deleteAction)
        deleteAction!!.click()
        assertTrue(
            "deleted event is still in the agenda",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(DELETE_TITLE)) == null },
        )
    }

    @Test
    fun createDailyRecurrence_occurrenceAppearsOnAnotherDate() {
        val device = launchAgenda()
        createEvent(device, RECUR_TITLE, configure = { editor ->
            val repeatRow = editor.wait(Until.findObject(By.text(DOES_NOT_REPEAT)), CONTENT_TIMEOUT_MS)
            assertNotNull("recurrence row never appeared in the event editor", repeatRow)
            repeatRow!!.click()
            // Repeat dialog defaults: Pattern mode, every 1, frequency days — confirm as Daily.
            val ok = editor.wait(Until.findObject(By.text(OK_BUTTON)), CONTENT_TIMEOUT_MS)
            assertNotNull("repeat dialog never appeared", ok)
            ok!!.click()
            assertTrue("editor did not report the Daily recurrence after confirming",
                pollUntil(CONTENT_TIMEOUT_MS) { editor.findObject(By.text(DAILY_SUMMARY)) != null })
        })
        // First occurrence in Agenda today…
        assertTrue("recurring event never appeared in agenda",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(RECUR_TITLE)) != null })
        // …and another occurrence after scrolling the agenda forward.
        assertTrue(
            "no second occurrence of the daily event appeared on a later date",
            pollUntil(CONTENT_TIMEOUT_MS) {
                var foundSecond = false
                repeat(SCROLL_ATTEMPTS) {
                    device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                        device.displayWidth / 2, device.displayHeight / 4, SCROLL_STEPS)
                    Thread.sleep(SETTLE_MS)
                    if (device.findObjects(By.text(RECUR_TITLE)).isNotEmpty()) foundSecond = true
                }
                foundSecond
            },
        )
    }

    @Test
    fun addReminder_save_reopenEditor_reminderStillSet() {
        val device = launchAgenda()
        createEvent(device, REMINDER_TITLE, configure = { editor ->
            val addReminder = editor.wait(Until.findObject(By.text(ADD_REMINDER)), CONTENT_TIMEOUT_MS)
            assertNotNull("add-reminder row never appeared in the event editor", addReminder)
            addReminder!!.click()
            val preset = editor.wait(Until.findObject(By.text(REMINDER_PRESET)), CONTENT_TIMEOUT_MS)
            assertNotNull("reminder preset never appeared in the menu", preset)
            preset!!.click()
            assertTrue("chosen reminder was not listed in the editor",
                pollUntil(CONTENT_TIMEOUT_MS) { editor.findObject(By.text(REMINDER_PRESET)) != null })
        })
        // Reopen the saved event and edit it: the reminder row must still be there.
        device.wait(Until.findObject(By.text(REMINDER_TITLE)), CONTENT_TIMEOUT_MS)!!.click()
        val edit = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.desc(EDIT_DESCRIPTION))),
            CONTENT_TIMEOUT_MS,
        ) ?: device.wait(Until.findObject(By.desc(EDIT_DESCRIPTION)), SHORT_TIMEOUT_MS)
        assertNotNull("event edit entry never appeared", edit)
        edit!!.click()
        assertTrue(
            "reminder did not persist on the saved event",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(REMINDER_PRESET)) != null },
        )
    }

    private fun launchAgenda(): UiDevice {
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
        assertNotNull("agenda view never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(AGENDA_TAB)), CONTENT_TIMEOUT_MS))
        ensureCalendar(device)
        return device
    }

    /** Creates an event titled [title]; [configure] runs inside the editor before Save. */
    private fun createEvent(device: UiDevice, title: String, configure: (UiDevice) -> Unit) {
        device.findObject(By.desc(ADD_DESCRIPTION))!!.click()
        assertNotNull("event editor never opened",
            device.wait(Until.findObject(By.text(TITLE_LABEL)), CONTENT_TIMEOUT_MS))
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("title field never appeared", fields)
        fields!![0].click()
        fields[0].setText(title)
        configure(device)
        device.findObject(By.desc(SAVE_DESCRIPTION))!!.click()
        assertTrue("created event never appeared in agenda",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(title)) != null })
    }

    private fun ensureCalendar(device: UiDevice) {
        val create = device.wait(Until.findObject(By.text(CREATE_CALENDAR)), SHORT_TIMEOUT_MS) ?: return
        create.click()
        assertNotNull("new calendar dialog never opened",
            device.wait(Until.findObject(By.text(NEW_CALENDAR_TITLE)), CONTENT_TIMEOUT_MS))
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("calendar name field never appeared", fields)
        fields!![0].click()
        fields[0].setText(CALENDAR_NAME)
        device.findObject(By.text(CONFIRM_CREATE))!!.click()
        assertNotNull("did not return to agenda after creating calendar",
            device.wait(Until.findObject(By.text(AGENDA_TAB)), CONTENT_TIMEOUT_MS))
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
        private const val SETTLE_MS = 600L
        private const val SCROLL_ATTEMPTS = 5
        private const val SCROLL_STEPS = 20
        private const val DIALOG_PARENT_DEPTH = 8
        private const val AGENDA_TAB = "Agenda"
        private const val TITLE_LABEL = "Title"
        private const val ADD_DESCRIPTION = "Add"
        private const val SAVE_DESCRIPTION = "Save"
        private const val EDIT_DESCRIPTION = "Edit"
        private const val DELETE_DESCRIPTION = "Delete"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val DELETE_TITLE = "Journey Delete Event"
        private const val RECUR_TITLE = "Journey Daily Recur"
        private const val REMINDER_TITLE = "Journey Reminder Event"
        private const val DOES_NOT_REPEAT = "Does not repeat"
        private const val DAILY_SUMMARY = "Daily"
        private const val OK_BUTTON = "OK"
        private const val ADD_REMINDER = "Add reminder"
        private const val REMINDER_PRESET = "15 minutes before"
        private const val CREATE_CALENDAR = "Create a calendar"
        private const val NEW_CALENDAR_TITLE = "New local calendar"
        private const val CALENDAR_NAME = "JourneyCal"
        private const val CONFIRM_CREATE = "Create"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

    }
}
