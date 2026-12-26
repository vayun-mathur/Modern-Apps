package com.vayunmathur.calendar.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CANCEL_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CONTENT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DEFAULT_CALENDAR_NAME
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_DATE
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.GO_TO_DATE_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.GO_TO_DATE_PREFIX
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.SHORT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.TODAY_DESCRIPTION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E smoke & home-chrome journeys for `:calendar`:
 * - permission grant clearing the AppPermissionsGate into the calendar home
 * - automatic creation of the default local calendar (`My Calendar`) when none exists
 * - empty vs seeded event rendering and event detail navigation
 * - Go-to-date dialog Cancel & Confirm plus the Today jump action.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private lateinit var harness: CalendarTestHarness

    @Before
    fun setUp() {
        harness = CalendarTestHarness()
        harness.resetState()
    }

    @Test
    fun launch_grantsPermissions_showsHomeAndAutoCreatesDefaultCalendar() {
        harness.launchHome()

        // Default layout is Full Week ("W7"), with Today / Settings / Add chrome visible.
        assertNotNull(
            "default Full Week view switcher never appeared",
            harness.device.wait(Until.findObject(By.desc("Calendar view: Full Week")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "short Full Week label never appeared",
            harness.device.findObject(By.text("W7")),
        )
        assertNotNull(
            "Today button missing from home top bar",
            harness.device.findObject(By.desc(TODAY_DESCRIPTION)),
        )

        // Fresh launch with no writable calendars must auto-create "My Calendar".
        harness.openSettings()
        assertNotNull(
            "default local calendar '$DEFAULT_CALENDAR_NAME' was not auto-created on load",
            harness.scrollUntilVisible(By.text(DEFAULT_CALENDAR_NAME)),
        )
        harness.clickBack()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun emptyAndSeededStates_renderAndOpenEventDetail() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)

        // Empty state at deterministic date: date header renders, no seeded events present.
        harness.launchAtDate(FIXED_DATE)
        harness.switchLayout("Agenda", "A")
        assertNotNull(
            "deterministic date heading never rendered in empty Agenda",
            harness.device.wait(
                Until.findObject(By.text(harness.formattedWeekdayDate(FIXED_DATE))),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertNull(
            "unexpected seeded event appeared in empty calendar",
            harness.device.findObject(By.text(SEEDED_TIMED_TITLE)),
        )

        // Seed deterministic timed + all-day events and relaunch at FIXED_DATE.
        harness.seedTimedEvent(
            calendarId = calId,
            title = SEEDED_TIMED_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
            description = SEEDED_DESCRIPTION,
            location = SEEDED_LOCATION,
            reminders = listOf(15),
        )
        harness.seedAllDayEvent(
            calendarId = calId,
            title = SEEDED_ALL_DAY_TITLE,
            startDate = FIXED_DATE,
            spanDays = 1,
        )

        harness.launchAtDate(FIXED_DATE)
        val timedNode = harness.findEvent(SEEDED_TIMED_TITLE)
        assertNotNull("seeded timed event never appeared in Agenda", timedNode)
        assertNotNull("seeded all-day event never appeared in Agenda", harness.findEvent(SEEDED_ALL_DAY_TITLE))

        // Open event detail and verify every field renders cleanly.
        timedNode!!.click()
        assertNotNull(
            "event title missing in detail screen",
            harness.device.wait(Until.findObject(By.text(SEEDED_TIMED_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "calendar display name missing in detail screen",
            harness.device.wait(Until.findObject(By.text(DEFAULT_CALENDAR_NAME)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "event description missing in detail screen",
            harness.device.wait(Until.findObject(By.text(SEEDED_DESCRIPTION)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "event location missing in detail screen",
            harness.device.wait(Until.findObject(By.text(SEEDED_LOCATION)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "event reminder missing in detail screen",
            harness.device.wait(Until.findObject(By.text("15 minutes before")), SHORT_TIMEOUT_MS),
        )

        harness.clickBack()
        assertNotNull(
            "back from event detail did not return to home",
            harness.findEvent(SEEDED_TIMED_TITLE),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun goToDateDialog_cancelAndConfirm_andTodayJump() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchAtDate(FIXED_DATE)

        val fixedHeader = harness.monthYearHeader(FIXED_DATE)
        val dateTrigger =
            harness.device.wait(
                Until.findObject(By.descContains(GO_TO_DATE_PREFIX)),
                CONTENT_TIMEOUT_MS,
            )
        assertNotNull("Go to date top bar button never appeared", dateTrigger)

        // Cancel path: open Go-to-date dialog and dismiss without changing the date.
        dateTrigger!!.click()
        val cancel = harness.device.wait(Until.findObject(By.text(CANCEL_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Go to date Cancel button never appeared", cancel)
        assertNotNull(
            "Go to date confirm button never appeared",
            harness.device.wait(Until.findObject(By.text(GO_TO_DATE_BUTTON)), SHORT_TIMEOUT_MS),
        )
        cancel!!.click()
        assertTrue(
            "Go to date dialog did not dismiss on Cancel",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(GO_TO_DATE_BUTTON)) == null
            },
        )
        assertNotNull(
            "date header drifted after cancelling Go to date",
            harness.device.findObject(By.text(fixedHeader)),
        )

        // Confirm path: open Go-to-date dialog and confirm.
        harness.device.wait(Until.findObject(By.descContains(GO_TO_DATE_PREFIX)), CONTENT_TIMEOUT_MS)!!.click()
        val confirm = harness.device.wait(Until.findObject(By.text(GO_TO_DATE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Go to date confirm button never appeared on reopen", confirm)
        confirm!!.click()
        assertTrue(
            "Go to date dialog did not dismiss on Confirm",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(GO_TO_DATE_BUTTON)) == null
            },
        )

        // Today action jumps back from FIXED_DATE to the device's current date.
        val todayButton = harness.device.wait(Until.findObject(By.desc(TODAY_DESCRIPTION)), CONTENT_TIMEOUT_MS)
        assertNotNull("Today action missing", todayButton)
        todayButton!!.click()
        assertTrue(
            "Today button did not jump to the current day",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.descContains(", today")) != null
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val SEEDED_TIMED_TITLE = "E2E Seeded Standup"
        private const val SEEDED_ALL_DAY_TITLE = "E2E Seeded Conference"
        private const val SEEDED_DESCRIPTION = "Deterministic agenda review notes"
        private const val SEEDED_LOCATION = "Building 4 Room 201"
    }
}
