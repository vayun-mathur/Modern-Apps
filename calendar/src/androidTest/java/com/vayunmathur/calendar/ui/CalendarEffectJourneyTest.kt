package com.vayunmathur.calendar.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.ADD_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CANCEL_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CONTENT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DEFAULT_CALENDAR_NAME
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_DATE
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.OK_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.SHORT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.TITLE_LABEL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect journeys for `:calendar`:
 * - deleting a non-recurring event removes it from agenda and provider
 * - deleting a recurring event: menu dismiss (cancel), Delete this event, Delete all events
 * - recurrence dialog: Cancel, Pattern frequencies (days/weeks/months/years), Count/Until/Never,
 *   Specific dates mode, Remove recurrence, and Daily series rendering multiple occurrences
 * - reminders: add preset, remove preset, Custom reminder dialog Cancel & Add, persistence on detail + editor.
 */
@RunWith(AndroidJUnit4::class)
class CalendarEffectJourneyTest {
    private lateinit var harness: CalendarTestHarness

    @Before
    fun setUp() {
        harness = CalendarTestHarness()
        harness.resetState(defaultLayout = CalendarViewModel.CalendarLayout.Agenda)
    }

    @Test
    fun deleteEvent_fromDetail_eventGoneFromAgenda() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = calId,
            title = DELETE_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
        )
        harness.launchAtDate(FIXED_DATE)

        val chip = harness.findEvent(DELETE_TITLE)
        assertNotNull("seeded event never appeared in agenda", chip)
        chip!!.click()

        harness.clickDelete()
        assertTrue(
            "deleted event is still in the agenda",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text(DELETE_TITLE)) == null },
        )
        assertFalse("deleted event still exists in provider", harness.providerHasEvent(DELETE_TITLE))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun deleteRecurringEvent_cancelMenu_deleteSingleAndDeleteAll() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = calId,
            title = RECUR_DELETE_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
            rrule = "FREQ=DAILY;COUNT=5",
        )
        harness.launchAtDate(FIXED_DATE)

        val firstChip = harness.findEvent(RECUR_DELETE_TITLE)
        assertNotNull("recurring event never appeared in agenda", firstChip)
        firstChip!!.click()

        // Open delete menu and dismiss (Cancel): event must stay intact on detail screen.
        harness.clickDelete()
        assertNotNull(
            "Delete this event menu item missing",
            harness.device.wait(Until.findObject(By.text(DELETE_THIS_EVENT)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Delete all events menu item missing",
            harness.device.wait(Until.findObject(By.text(DELETE_ALL_EVENTS)), SHORT_TIMEOUT_MS),
        )
        harness.device.pressBack()
        assertTrue(
            "delete menu did not dismiss on back",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(DELETE_ALL_EVENTS)) == null
            },
        )
        assertNotNull(
            "dismissing delete menu should remain on event detail",
            harness.device.findObject(By.text(RECUR_DELETE_TITLE)),
        )

        // Delete only this occurrence: other occurrences must remain in agenda.
        harness.clickDelete()
        harness.device.wait(Until.findObject(By.text(DELETE_THIS_EVENT)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "remaining occurrences of recurring event vanished after deleting one",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObjects(By.text(RECUR_DELETE_TITLE)).isNotEmpty()
            },
        )

        // Open a remaining occurrence and delete the whole series.
        harness.findEvent(RECUR_DELETE_TITLE)!!.click()
        harness.clickDelete()
        harness.device.wait(Until.findObject(By.text(DELETE_ALL_EVENTS)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "recurring series still visible after Delete all events",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(RECUR_DELETE_TITLE)) == null
            },
        )
        assertFalse("recurring series still exists in provider", harness.providerHasEvent(RECUR_DELETE_TITLE))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun recurrenceDialog_cancelOptionsRemove_andDailySeriesRendersMultipleOccurrences() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()

        harness.openAddEvent()
        harness.setLabeledField(TITLE_LABEL, RECUR_TITLE)

        // Cancel recurrence dialog: editor keeps "Does not repeat".
        harness.scrollUntilVisible(By.text(DOES_NOT_REPEAT))!!.click()
        assertNotNull(
            "Repeat mode Pattern missing",
            harness.device.wait(Until.findObject(By.text("Pattern")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Repeat mode Specific dates missing", harness.device.findObject(By.text("Specific dates")))
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        assertNotNull(
            "editor should remain 'Does not repeat' after Cancel",
            harness.device.wait(Until.findObject(By.text(DOES_NOT_REPEAT)), CONTENT_TIMEOUT_MS),
        )

        // Exercise Pattern frequencies (weeks, months, years, days) + Count & Until + Specific dates.
        harness.device.findObject(By.text(DOES_NOT_REPEAT))!!.click()
        assertNotNull(
            "Repeat dialog never reopened",
            harness.device.wait(Until.findObject(By.text("days ▼")), CONTENT_TIMEOUT_MS),
        )

        // Weekly frequency reveals weekday toggle grid.
        harness.device.findObject(By.text("days ▼"))!!.click()
        harness.device.wait(Until.findObject(By.text("weeks")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "On days of week section missing for weekly frequency",
            harness.device.wait(Until.findObject(By.text("On days of week")), CONTENT_TIMEOUT_MS),
        )

        // Monthly frequency reveals "On" preset dropdown.
        harness.device.findObject(By.text("weeks ▼"))!!.click()
        harness.device.wait(Until.findObject(By.text("months")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "monthly On dropdown missing",
            harness.device.wait(Until.findObject(By.text("On")), CONTENT_TIMEOUT_MS),
        )

        // Yearly frequency reveals "On" preset dropdown.
        harness.device.findObject(By.text("months ▼"))!!.click()
        harness.device.wait(Until.findObject(By.text("years")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "yearly On dropdown missing",
            harness.device.wait(Until.findObject(By.text("On")), CONTENT_TIMEOUT_MS),
        )

        // Back to days + exercise Count & Until end conditions.
        harness.device.findObject(By.text("years ▼"))!!.click()
        harness.device.wait(Until.findObject(By.text("days")), CONTENT_TIMEOUT_MS)!!.click()
        harness.device.findObject(By.text("Until"))!!.click()
        assertNotNull(
            "Until date field never appeared",
            harness.device.wait(Until.findObject(By.textContains("Until:")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text("Count"))!!.click()
        harness.device.findObject(By.text(OK_BUTTON))!!.click()
        assertTrue(
            "editor did not show Daily count recurrence summary",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.textContains(DAILY_SUMMARY)) != null
            },
        )

        // Remove recurrence reverts back to "Does not repeat".
        val removeRecur = harness.device.wait(Until.findObject(By.desc("Remove recurrence")), CONTENT_TIMEOUT_MS)
        assertNotNull("Remove recurrence control never appeared", removeRecur)
        removeRecur!!.click()
        assertNotNull(
            "editor did not revert to 'Does not repeat' after Remove",
            harness.device.wait(Until.findObject(By.text(DOES_NOT_REPEAT)), CONTENT_TIMEOUT_MS),
        )

        // Exercise Specific dates tab (Add date -> Cancel), then switch to Pattern Daily (Never) and confirm.
        harness.device.findObject(By.text(DOES_NOT_REPEAT))!!.click()
        harness.device.wait(Until.findObject(By.text("Specific dates")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Specific dates header missing",
            harness.device.wait(Until.findObject(By.text("Repeats on these dates")), CONTENT_TIMEOUT_MS),
        )
        val addDateBtn = harness.device.wait(Until.findObject(By.text("Add date")), CONTENT_TIMEOUT_MS)
        assertNotNull("Add date button missing in Specific dates mode", addDateBtn)
        addDateBtn!!.click()
        harness.device.wait(Until.findObject(By.text(CANCEL_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()

        harness.device.wait(Until.findObject(By.text("Pattern")), CONTENT_TIMEOUT_MS)!!.click()
        harness.device.wait(Until.findObject(By.text(OK_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "editor did not report Daily recurrence after confirming",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(DAILY_SUMMARY)) != null
            },
        )

        harness.clickSave()
        assertTrue(
            "daily recurring event did not render multiple occurrences across dates in Agenda",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                if (harness.device.findObjects(By.text(RECUR_TITLE)).size >= 2) return@pollUntil true
                harness.scrollDown()
                harness.device.findObjects(By.text(RECUR_TITLE)).size >= 2
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun reminders_presetAddRemove_customCancelAndConfirm_persistsAfterSave() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()

        harness.openAddEvent()
        harness.setLabeledField(TITLE_LABEL, REMINDER_TITLE)

        // Add preset reminder and remove it.
        harness.scrollUntilVisible(By.text(ADD_REMINDER))!!.click()
        harness.waitFor(By.text(REMINDER_15M), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "chosen reminder was not listed in editor",
            harness.scrollUntilVisible(By.text(REMINDER_15M)),
        )
        val removeRem =
            harness.device.wait(
                Until.findObject(By.desc("Remove reminder: $REMINDER_15M")),
                CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Remove reminder control missing", removeRem)
        removeRem!!.click()
        assertTrue(
            "reminder was not removed",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text(REMINDER_15M)) == null },
        )

        // Custom reminder dialog: Cancel does not add; Add confirms default 15 minutes before.
        harness.scrollUntilVisible(By.text(ADD_REMINDER))!!.click()
        harness.scrollUntilVisible(By.text("Custom"), maxSwipes = 2)?.click()
            ?: harness.device.wait(Until.findObject(By.text("Custom")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Custom reminder dialog title missing",
            harness.device.wait(Until.findObject(By.text("Custom reminder")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("Hours wheel label missing", harness.device.findObject(By.text("Hours")))
        assertNotNull("Minutes wheel label missing", harness.device.findObject(By.text("Minutes")))
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        assertTrue(
            "Custom reminder Cancel should not add reminder",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text("Custom reminder")) == null &&
                    harness.device.findObject(By.text(REMINDER_15M)) == null
            },
        )

        // Reopen Custom reminder dialog and confirm Add.
        harness.scrollUntilVisible(By.text(ADD_REMINDER))!!.click()
        harness.device.wait(Until.findObject(By.text("Custom")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Custom reminder dialog did not reopen",
            harness.device.wait(Until.findObject(By.text("Custom reminder")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(ADD_BUTTON))!!.click()
        assertTrue(
            "Custom reminder Add did not list 15 minutes before",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text(REMINDER_15M)) != null },
        )

        // Also add a second preset ("1 hour before") and save.
        harness.scrollUntilVisible(By.text(ADD_REMINDER))!!.click()
        harness.device.wait(Until.findObject(By.text(REMINDER_1H)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "1 hour before reminder was not listed",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text(REMINDER_1H)) != null },
        )
        harness.clickSave()
        assertNotNull(
            "did not return to calendar home after saving reminder event",
            harness.waitFor(By.desc(CalendarTestHarness.ADD_DESCRIPTION), CONTENT_TIMEOUT_MS),
        )

        // Open detail and verify reminders render, then reopen editor and verify persistence.
        val savedChip = harness.findEvent(REMINDER_TITLE)
        assertNotNull("saved reminder event never appeared in agenda", savedChip)
        try {
            savedChip!!.click()
        } catch (_: androidx.test.uiautomator.StaleObjectException) {
            val refreshed = harness.findEvent(REMINDER_TITLE)
            assertNotNull("saved reminder event vanished before click", refreshed)
            refreshed!!.click()
        }
        assertNotNull(
            "Reminders section missing on event detail",
            harness.device.wait(Until.findObject(By.text("Reminders")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "persisted reminders missing on event detail",
            harness.device.wait(Until.findObject(By.text("$REMINDER_15M, $REMINDER_1H")), CONTENT_TIMEOUT_MS),
        )

        harness.clickEdit()
        assertNotNull(
            "15m reminder did not persist in reopened editor",
            harness.scrollUntilVisible(By.text(REMINDER_15M)),
        )
        assertNotNull(
            "1h reminder did not persist in reopened editor",
            harness.scrollUntilVisible(By.text(REMINDER_1H)),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val DELETE_TITLE = "Journey Delete Event"
        private const val RECUR_DELETE_TITLE = "Recur Delete Series"
        private const val RECUR_TITLE = "Journey Daily Recur"
        private const val REMINDER_TITLE = "Journey Reminder Event"
        private const val DELETE_THIS_EVENT = "Delete this event"
        private const val DELETE_ALL_EVENTS = "Delete all events"
        private const val DOES_NOT_REPEAT = "Does not repeat"
        private const val DAILY_SUMMARY = "Daily"
        private const val ADD_REMINDER = "Add reminder"
        private const val REMINDER_15M = "15 minutes before"
        private const val REMINDER_1H = "1 hour before"
    }
}
