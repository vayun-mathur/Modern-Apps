package com.vayunmathur.calendar.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CONTENT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DEFAULT_CALENDAR_NAME
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_DATE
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
 * E2E journeys for editing events:
 * - edit cancel/back discards draft changes; edit save persists title & updates detail/agenda
 * - recurring event save-scope menu: dismiss (cancel), Save all events, Save this event (detach).
 */
@RunWith(AndroidJUnit4::class)
class CalendarEditTest {
    private lateinit var harness: CalendarTestHarness

    @Before
    fun setUp() {
        harness = CalendarTestHarness()
        harness.resetState(defaultLayout = CalendarViewModel.CalendarLayout.Agenda)
    }

    @Test
    fun openEvent_editTitle_cancelDiscards_confirmSaves() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = calId,
            title = ORIGINAL_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
        )
        harness.launchAtDate(FIXED_DATE)

        val chip = harness.findEvent(ORIGINAL_TITLE)
        assertNotNull("seeded event never appeared in agenda", chip)
        chip!!.click()

        // Cancel edit: type a new title, navigate back without saving -> original title stays intact.
        harness.clickEdit()
        harness.setLabeledField(TITLE_LABEL, DISCARDED_TITLE)
        harness.clickBack()
        assertNotNull(
            "original title should remain after cancelling edit",
            harness.device.wait(Until.findObject(By.text(ORIGINAL_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertFalse("discarded edit must not persist", harness.providerHasEvent(DISCARDED_TITLE))

        // Confirm edit: type updated title and save -> updated title appears in detail and agenda.
        harness.clickEdit()
        harness.setLabeledField(TITLE_LABEL, UPDATED_TITLE)
        harness.clickSave()
        assertNotNull(
            "edited title never appeared on detail screen",
            harness.device.wait(Until.findObject(By.text(UPDATED_TITLE)), CONTENT_TIMEOUT_MS),
        )
        harness.clickBack()
        assertNotNull("edited title never appeared in agenda", harness.findEvent(UPDATED_TITLE))
        assertTrue("edited title missing from provider", harness.providerHasEvent(UPDATED_TITLE))
        assertFalse("old title still in provider", harness.providerHasEvent(ORIGINAL_TITLE))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun editRecurringEvent_scopeMenu_dismissAndSaveAllEvents() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = calId,
            title = SERIES_ORIGINAL_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
            rrule = "FREQ=DAILY;COUNT=5",
        )
        harness.launchAtDate(FIXED_DATE)

        val occurrence = harness.findEvent(SERIES_ORIGINAL_TITLE)
        assertNotNull("recurring series never appeared in agenda", occurrence)
        occurrence!!.click()

        harness.clickEdit()
        harness.setLabeledField(TITLE_LABEL, SERIES_UPDATED_TITLE)
        harness.clickSave()

        // All three recurring save-scope options must be offered.
        assertNotNull(
            "Save this event option missing",
            harness.device.wait(Until.findObject(By.text(SAVE_THIS_EVENT)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Save this and following events option missing",
            harness.device.wait(Until.findObject(By.text(SAVE_THIS_AND_FOLLOWING)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Save all events option missing",
            harness.device.wait(Until.findObject(By.text(SAVE_ALL_EVENTS)), SHORT_TIMEOUT_MS),
        )

        // Dismiss scope menu without saving (cancel path) -> remains on editor.
        harness.device.pressBack()
        assertTrue(
            "scope menu did not dismiss on back",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(SAVE_ALL_EVENTS)) == null
            },
        )
        assertNotNull(
            "dismissing scope menu should stay on editor",
            harness.device.findObject(By.text(TITLE_LABEL)),
        )

        // Reopen scope menu and confirm Save all events.
        harness.clickSave()
        harness.device.wait(Until.findObject(By.text(SAVE_ALL_EVENTS)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "updated series title never appeared on detail",
            harness.device.wait(Until.findObject(By.text(SERIES_UPDATED_TITLE)), CONTENT_TIMEOUT_MS),
        )
        harness.clickBack()
        assertTrue(
            "updated series title should appear across multiple occurrences in agenda",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObjects(By.text(SERIES_UPDATED_TITLE)).size >= 2
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun editRecurringEvent_saveThisEvent_detachesSingleOccurrence() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = calId,
            title = DETACH_SERIES_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
            rrule = "FREQ=DAILY;COUNT=4",
        )
        harness.launchAtDate(FIXED_DATE)

        val firstOccurrence = harness.findEvent(DETACH_SERIES_TITLE)
        assertNotNull("detach test series never appeared in agenda", firstOccurrence)
        firstOccurrence!!.click()

        harness.clickEdit()
        harness.setLabeledField(TITLE_LABEL, DETACHED_SINGLE_TITLE)
        harness.clickSave()
        val saveThis = harness.device.wait(Until.findObject(By.text(SAVE_THIS_EVENT)), CONTENT_TIMEOUT_MS)
        assertNotNull("Save this event option missing", saveThis)
        saveThis!!.click()

        // Wait for editor to pop back to detail, then return to agenda.
        assertTrue(
            "editor did not close after Save this event",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(TITLE_LABEL)) == null
            },
        )
        harness.clickBack()

        assertNotNull("detached occurrence never appeared in agenda", harness.findEvent(DETACHED_SINGLE_TITLE))
        assertNotNull(
            "remaining series occurrences vanished after detaching one",
            harness.findEvent(DETACH_SERIES_TITLE),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val ORIGINAL_TITLE = "Journey Edit Me"
        private const val DISCARDED_TITLE = "Journey Discarded Title"
        private const val UPDATED_TITLE = "Journey Edited Title"
        private const val SERIES_ORIGINAL_TITLE = "Scoped Series Event"
        private const val SERIES_UPDATED_TITLE = "Scoped Series Updated"
        private const val DETACH_SERIES_TITLE = "Detach Series Event"
        private const val DETACHED_SINGLE_TITLE = "Detached Day One"
        private const val SAVE_THIS_EVENT = "Save this event"
        private const val SAVE_THIS_AND_FOLLOWING = "Save this and following events"
        private const val SAVE_ALL_EVENTS = "Save all events"
    }
}
