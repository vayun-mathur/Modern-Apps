package com.vayunmathur.calendar.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CONTENT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DEFAULT_CALENDAR_NAME
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_DATE
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_NEXT_MONTH
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.TITLE_LABEL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for every calendar view mode (empty & seeded), period swiping,
 * event opening from grid/list views, and month day long-press creation.
 */
@RunWith(AndroidJUnit4::class)
class CalendarViewsTest {
    private lateinit var harness: CalendarTestHarness

    @Before
    fun setUp() {
        harness = CalendarTestHarness()
        harness.resetState()
    }

    @Test
    fun switchAllViews_emptyState_rendersCleanly() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchAtDate(FIXED_DATE)

        for ((prettyName, shortLabel) in ALL_LAYOUTS) {
            harness.switchLayout(prettyName, shortLabel)
            assertEquals(
                "app left foreground on layout $prettyName",
                harness.packageName,
                harness.device.currentPackageName,
            )
        }
    }

    @Test
    fun seededEvents_renderAcrossAgendaDayWeekMonthAndMonthAgenda() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = calId,
            title = TIMED_EVENT_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
        )
        harness.seedAllDayEvent(
            calendarId = calId,
            title = ALL_DAY_EVENT_TITLE,
            startDate = FIXED_DATE,
            spanDays = 2,
        )

        harness.launchAtDate(FIXED_DATE)

        // Full Week (default): both all-day spanning bar and early timed event visible.
        assertNotNull("timed event missing in Full Week", harness.findEvent(TIMED_EVENT_TITLE))
        assertNotNull("all-day event missing in Full Week", harness.findEvent(ALL_DAY_EVENT_TITLE))

        // Work Week (Mon-Fri; FIXED_DATE is Monday Jun 15, 2026).
        harness.switchLayout("Work Week", "W5")
        assertNotNull("timed event missing in Work Week", harness.findEvent(TIMED_EVENT_TITLE))
        assertNotNull("all-day event missing in Work Week", harness.findEvent(ALL_DAY_EVENT_TITLE))

        // Day view.
        harness.switchLayout("Day", "D")
        assertNotNull("timed event missing in Day view", harness.findEvent(TIMED_EVENT_TITLE))
        assertNotNull("all-day event missing in Day view", harness.findEvent(ALL_DAY_EVENT_TITLE))

        // Agenda view.
        harness.switchLayout("Agenda", "A")
        assertNotNull("timed event missing in Agenda view", harness.findEvent(TIMED_EVENT_TITLE))
        assertNotNull("all-day event missing in Agenda view", harness.findEvent(ALL_DAY_EVENT_TITLE))

        // Month view + open event detail directly from Month grid.
        harness.switchLayout("Month", "M")
        val monthAllDay = harness.findEvent(ALL_DAY_EVENT_TITLE)
        assertNotNull("all-day spanning bar missing in Month view", monthAllDay)
        assertNotNull("timed event missing in Month view", harness.findEvent(TIMED_EVENT_TITLE))
        monthAllDay!!.click()
        assertNotNull(
            "tapping event in Month view did not open EventScreen",
            harness.device.wait(Until.findObject(By.text(ALL_DAY_EVENT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        harness.clickBack()
        assertNotNull(
            "back from detail did not return to Month view",
            harness.device.wait(Until.findObject(By.desc("Calendar view: Month")), CONTENT_TIMEOUT_MS),
        )

        // Month + Agenda combined view.
        harness.switchLayout("Month + Agenda", "MA")
        assertNotNull("timed event missing in Month + Agenda", harness.findEvent(TIMED_EVENT_TITLE))
        assertNotNull("all-day event missing in Month + Agenda", harness.findEvent(ALL_DAY_EVENT_TITLE))

        // Summary & Compact layouts.
        harness.switchLayout("Full Week Summary", "W7S")
        assertNotNull("timed event missing in Full Week Summary", harness.findEvent(TIMED_EVENT_TITLE))
        assertNotNull("all-day event missing in Full Week Summary", harness.findEvent(ALL_DAY_EVENT_TITLE))

        harness.switchLayout("Full Week Compact", "W7C")
        assertNotNull("timed event missing in Full Week Compact", harness.findEvent(TIMED_EVENT_TITLE))
        assertNotNull("all-day event missing in Full Week Compact", harness.findEvent(ALL_DAY_EVENT_TITLE))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun monthView_swipeChangesMonth_andLongClickOpensEditor() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchAtDate(FIXED_DATE)
        harness.switchLayout("Month", "M")

        val fixedHeader = harness.monthYearHeader(FIXED_DATE)
        val nextHeader = harness.monthYearHeader(FIXED_NEXT_MONTH)
        assertNotNull("initial month header '$fixedHeader' missing", harness.device.findObject(By.text(fixedHeader)))

        // Swipe left to advance one month (Jun 2026 -> Jul 2026).
        val y = harness.device.displayHeight / 2
        harness.device.swipe(
            harness.device.displayWidth * 4 / 5,
            y,
            harness.device.displayWidth / 5,
            y,
            16,
        )
        assertTrue(
            "swiping left in Month view did not advance to '$nextHeader'",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text(nextHeader)) != null },
        )

        // Swipe right to return to Jun 2026.
        harness.device.swipe(
            harness.device.displayWidth / 5,
            y,
            harness.device.displayWidth * 4 / 5,
            y,
            16,
        )
        assertTrue(
            "swiping right in Month view did not return to '$fixedHeader'",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text(fixedHeader)) != null },
        )

        // Long-press day 15 cell to open the create-event editor pre-seeded on that day.
        val dayCell =
            harness.device.wait(
                Until.findObject(By.desc(harness.formattedWeekdayDate(FIXED_DATE))),
                CONTENT_TIMEOUT_MS,
            ) ?: harness.device.wait(Until.findObject(By.text("15")), CONTENT_TIMEOUT_MS)
        assertNotNull("day 15 cell missing in Month view", dayCell)
        dayCell!!.longClick()
        assertNotNull(
            "long-pressing a month day cell did not open the event editor",
            harness.device.wait(Until.findObject(By.text(TITLE_LABEL)), CONTENT_TIMEOUT_MS),
        )
        harness.clickBack()
        assertNotNull(
            "back from editor did not return to Month view",
            harness.device.wait(Until.findObject(By.desc("Calendar view: Month")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val TIMED_EVENT_TITLE = "View Timed Alpha"
        private const val ALL_DAY_EVENT_TITLE = "View AllDay Span"

        private val ALL_LAYOUTS =
            listOf(
                "Agenda" to "A",
                "Day" to "D",
                "Work Week" to "W5",
                "Full Week" to "W7",
                "Month" to "M",
                "Month + Agenda" to "MA",
                "Year" to "Y",
                "Work Week Summary" to "W5S",
                "Full Week Summary" to "W7S",
                "Work Week Compact" to "W5C",
                "Full Week Compact" to "W7C",
            )
    }
}
