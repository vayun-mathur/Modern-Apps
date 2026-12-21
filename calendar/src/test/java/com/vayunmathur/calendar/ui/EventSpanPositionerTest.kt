package com.vayunmathur.calendar.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calendar.data.Instance
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.vayunmathur.calendar.CalendarTestData as D

@RunWith(RobolectricTestRunner::class)
class EventSpanPositionerTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val dec20 = LocalDate(2026, 12, 20) // Sunday
    private val week1 = (0..6).map { dec20.plus(DatePeriod(days = it)) } // Sun Dec 20 .. Sat Dec 26
    private val week2 = (7..13).map { dec20.plus(DatePeriod(days = it)) } // Sun Dec 27 .. Sat Jan 2

    private fun allDaySpan(
        id: Long,
        eventID: Long,
        startDay: LocalDate,
        inclusiveEndDay: LocalDate,
        title: String,
    ): Instance =
        Instance(
            id = id,
            eventID = eventID,
            begin = D.at(startDay, 0),
            end = D.at(inclusiveEndDay.plus(DatePeriod(days = 1)), 0),
            timezone = "UTC",
            allDay = true,
            eventTitle = title,
            color = 0xFF0B8043.toInt(),
            rrule = null,
            calendarID = D.PERSONAL.id,
        )

    private fun timedSpan(
        id: Long,
        eventID: Long,
        startDay: LocalDate,
        startHour: Int,
        endDay: LocalDate,
        endHour: Int,
        title: String,
    ): Instance =
        Instance(
            id = id,
            eventID = eventID,
            begin = D.at(startDay, startHour),
            end = D.at(endDay, endHour),
            timezone = "UTC",
            allDay = false,
            eventTitle = title,
            color = 0xFF4285F4.toInt(),
            rrule = null,
            calendarID = D.PERSONAL.id,
        )

    // --- Pure span positioner tests -----------------------------------------

    @Test
    fun `multi-day event wrapping across week boundary clips and sets continuation flags`() {
        val vacation = allDaySpan(1, 10, LocalDate(2026, 12, 23), LocalDate(2026, 12, 27), "Christmas Vacation")

        val layout1 = computeSpanSegments(listOf(vacation), week1, spanningBandOnly = true)
        assertEquals(1, layout1.segments.size)
        val seg1 = layout1.segments.single()
        assertEquals(3, seg1.startCol) // Wed Dec 23
        assertEquals(6, seg1.endCol) // Sat Dec 26
        assertEquals(0, seg1.lane)
        assertFalse(seg1.continuesFromPrevious)
        assertTrue(seg1.continuesToNext)
        assertEquals(listOf(0, 0, 0, 1, 1, 1, 1), layout1.columnTopLanes)

        // Second week has only 1 day of the event (Sun Dec 27), still included with continuesFromPrevious = true.
        val layout2 = computeSpanSegments(listOf(vacation), week2, spanningBandOnly = true)
        assertEquals(1, layout2.segments.size)
        val seg2 = layout2.segments.single()
        assertEquals(0, seg2.startCol) // Sun Dec 27
        assertEquals(0, seg2.endCol)
        assertEquals(0, seg2.lane)
        assertTrue(seg2.continuesFromPrevious)
        assertFalse(seg2.continuesToNext)
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0), layout2.columnTopLanes)
    }

    @Test
    fun `continuations from previous week stay pinned at top and keep original start order`() {
        val earlierStart = allDaySpan(1, 10, LocalDate(2026, 12, 22), LocalDate(2026, 12, 28), "Earlier Trip")
        val laterStart = allDaySpan(2, 11, LocalDate(2026, 12, 24), LocalDate(2026, 12, 30), "Later Trip")
        val sundayFullWeek = allDaySpan(3, 12, LocalDate(2026, 12, 27), LocalDate(2027, 1, 2), "Full Week New")

        val layoutWeek1 = computeSpanSegments(listOf(laterStart, earlierStart), week1, spanningBandOnly = true)
        val w1Lanes = layoutWeek1.segments.associate { it.instance.eventTitle to it.lane }
        assertEquals(0, w1Lanes.getValue("Earlier Trip"))
        assertEquals(1, w1Lanes.getValue("Later Trip"))

        // In week 2, Earlier Trip (started Dec 22) stays above Later Trip (started Dec 24),
        // and both continuations stay above the brand-new Sunday full-week event.
        val layoutWeek2 =
            computeSpanSegments(
                listOf(sundayFullWeek, laterStart, earlierStart),
                week2,
                spanningBandOnly = true,
            )
        val w2Lanes = layoutWeek2.segments.associate { it.instance.eventTitle to it.lane }
        assertEquals(0, w2Lanes.getValue("Earlier Trip"))
        assertEquals(1, w2Lanes.getValue("Later Trip"))
        assertEquals(2, w2Lanes.getValue("Full Week New"))
    }

    @Test
    fun `event spanning wider than visible row marks both continuation flags`() {
        val trip = allDaySpan(2, 20, LocalDate(2026, 12, 18), LocalDate(2026, 12, 29), "Winter Trip")
        val layout = computeSpanSegments(listOf(trip), week1, spanningBandOnly = false)
        val seg = layout.segments.single()
        assertEquals(0, seg.startCol)
        assertEquals(6, seg.endCol)
        assertTrue(seg.continuesFromPrevious)
        assertTrue(seg.continuesToNext)
        assertEquals(List(7) { 1 }, layout.columnTopLanes)
    }

    @Test
    fun `work week clips weekend starts and ends with continuation flags`() {
        val workWeek = (1..5).map { dec20.plus(DatePeriod(days = it)) } // Mon Dec 21 .. Fri Dec 25
        val sunToTue = allDaySpan(1, 10, LocalDate(2026, 12, 20), LocalDate(2026, 12, 22), "Sun-Tue")
        val thuToSat = allDaySpan(2, 11, LocalDate(2026, 12, 24), LocalDate(2026, 12, 26), "Thu-Sat")
        val satOnly = allDaySpan(3, 12, LocalDate(2026, 12, 26), LocalDate(2026, 12, 26), "Sat-Only")

        val layout = computeSpanSegments(listOf(sunToTue, thuToSat, satOnly), workWeek, spanningBandOnly = false)
        assertEquals(2, layout.segments.size)
        // Non-overlapping -> both share lane 0!
        assertEquals(1, layout.laneCount)

        val first = layout.segments[0]
        assertEquals("Sun-Tue", first.instance.eventTitle)
        assertEquals(0, first.startCol)
        assertEquals(1, first.endCol)
        assertTrue(first.continuesFromPrevious)
        assertFalse(first.continuesToNext)

        val second = layout.segments[1]
        assertEquals("Thu-Sat", second.instance.eventTitle)
        assertEquals(3, second.startCol)
        assertEquals(4, second.endCol)
        assertFalse(second.continuesFromPrevious)
        assertTrue(second.continuesToNext)
        assertEquals(listOf(1, 1, 0, 1, 1), layout.columnTopLanes)
    }

    @Test
    fun `overlapping multi-day and single-day all-day events pack tightly with longer spans first`() {
        val longSpan = allDaySpan(1, 10, LocalDate(2026, 12, 21), LocalDate(2026, 12, 25), "Long")
        val shortOverlap = allDaySpan(2, 11, LocalDate(2026, 12, 21), LocalDate(2026, 12, 22), "Short")
        val laterInSameLane = allDaySpan(3, 12, LocalDate(2026, 12, 23), LocalDate(2026, 12, 24), "Later")
        val friSingleAllDay = allDaySpan(4, 13, LocalDate(2026, 12, 25), LocalDate(2026, 12, 25), "Fri Holiday")

        val layout =
            computeSpanSegments(
                listOf(friSingleAllDay, shortOverlap, laterInSameLane, longSpan),
                week1,
                spanningBandOnly = true,
            )
        assertEquals(2, layout.laneCount)
        val byTitle = layout.segments.associateBy { it.instance.eventTitle }
        assertEquals(0, byTitle.getValue("Long").lane)
        assertEquals(1, byTitle.getValue("Short").lane)
        // "Later" starts Wed (col 3) after "Short" ends Tue (col 2), reusing lane 1.
        assertEquals(1, byTitle.getValue("Later").lane)
        // "Fri Holiday" (col 5) starts after "Later" ends Thu (col 4), also reusing lane 1!
        assertEquals(1, byTitle.getValue("Fri Holiday").lane)
        assertEquals(listOf(0, 2, 2, 2, 2, 2, 0), layout.columnTopLanes)
    }

    @Test
    fun `spanningBandOnly includes single-day all-day and timed multi-day while excluding single-day timed`() {
        val singleAllDay = allDaySpan(1, 10, LocalDate(2026, 12, 22), LocalDate(2026, 12, 22), "Holiday")
        val timedMulti = timedSpan(2, 11, LocalDate(2026, 12, 23), 18, LocalDate(2026, 12, 25), 10, "Retreat")
        val singleTimed = timedSpan(3, 12, LocalDate(2026, 12, 24), 9, LocalDate(2026, 12, 24), 10, "Standup")

        val band = computeSpanSegments(listOf(singleAllDay, timedMulti, singleTimed), week1, spanningBandOnly = true)
        assertEquals(2, band.segments.size)
        assertEquals(setOf("Holiday", "Retreat"), band.segments.map { it.instance.eventTitle }.toSet())
        assertEquals(1, band.laneCount)

        val allEvents =
            computeSpanSegments(listOf(singleAllDay, timedMulti, singleTimed), week1, spanningBandOnly = false)
        assertEquals(3, allEvents.segments.size)
    }

    @Test
    fun `deduplicates identical instances while keeping distinct recurring occurrences`() {
        val occ1 = allDaySpan(101, 50, LocalDate(2026, 12, 20), LocalDate(2026, 12, 21), "Shift")
        val occ2 = allDaySpan(102, 50, LocalDate(2026, 12, 24), LocalDate(2026, 12, 25), "Shift")

        val layout = computeSpanSegments(listOf(occ1, occ1, occ2), week1, spanningBandOnly = true)
        assertEquals(2, layout.segments.size)
        assertEquals(1, layout.laneCount)
    }

    @Test
    fun `empty days or instances returns empty layout`() {
        assertEquals(SpanLayout(emptyList(), 0, emptyList()), computeSpanSegments(emptyList(), emptyList()))
        assertEquals(SpanLayout(emptyList(), 0, List(7) { 0 }), computeSpanSegments(emptyList(), week1))
    }

    // --- Compose UI rendering tests -----------------------------------------

    @Test
    fun `AllDayRow renders overlapping multi-day and single-day events once each and handles clicks`() {
        val vacation = allDaySpan(1, 10, LocalDate(2026, 12, 23), LocalDate(2026, 12, 27), "Christmas Vacation")
        val xmasDay = allDaySpan(2, 11, LocalDate(2026, 12, 25), LocalDate(2026, 12, 25), "Christmas Day")
        val allDayByDate =
            week1.associateWith { d ->
                listOf(vacation, xmasDay).filter { d in it.spanDays }
            }
        var clicked: Instance? = null

        rule.setContent {
            Box(Modifier.size(411.dp, 100.dp)) {
                AllDayRow(
                    allDayByDate = allDayByDate,
                    events = emptyMap(),
                    calendars = mapOf(D.PERSONAL.id to D.PERSONAL),
                    weekDays = week1,
                    onEventClick = { clicked = it },
                )
            }
        }

        rule.onAllNodesWithText("Christmas Vacation").assertCountEquals(1)
        rule.onAllNodesWithText("Christmas Day").assertCountEquals(1)
        rule.onNodeWithText("Christmas Vacation").assertIsDisplayed().performClick()
        assertEquals(vacation, clicked)
        rule.onNodeWithText("Christmas Day").assertIsDisplayed().performClick()
        assertEquals(xmasDay, clicked)
    }

    @Test
    fun `MonthWeekRow renders multi-day and all-day events once alongside single-day timed events`() {
        val vacation = allDaySpan(1, 10, LocalDate(2026, 12, 23), LocalDate(2026, 12, 27), "Christmas Vacation")
        val xmasEve = allDaySpan(3, 12, LocalDate(2026, 12, 24), LocalDate(2026, 12, 24), "Christmas Eve")
        val dinner =
            D.instance(
                id = 2,
                eventID = 11,
                date = LocalDate(2026, 12, 24),
                startHour = 19,
                endHour = 21,
                title = "Holiday Dinner",
            )
        var clickedEvent: Instance? = null
        var clickedDay: LocalDate? = null

        rule.setContent {
            Box(Modifier.size(411.dp, 180.dp)) {
                MonthWeekRow(
                    modifier = Modifier.size(411.dp, 180.dp),
                    weekSunday = dec20,
                    vEventsByID = emptyMap(),
                    calendars = mapOf(D.PERSONAL.id to D.PERSONAL),
                    onEventClick = { clickedEvent = it },
                    onDayClick = { clickedDay = it },
                    onDayLongClick = {},
                    context = context,
                    viewingMonth = 12,
                    allInstances = listOf(vacation, xmasEve, dinner),
                    today = dec20,
                )
            }
        }

        rule.onAllNodesWithText("Christmas Vacation").assertCountEquals(1)
        rule.onAllNodesWithText("Christmas Eve").assertCountEquals(1)
        rule.onNodeWithText("Christmas Vacation").assertIsDisplayed().performClick()
        assertEquals(vacation, clickedEvent)

        rule.onNodeWithText("Holiday Dinner").assertIsDisplayed().performClick()
        assertEquals(dinner, clickedEvent)

        rule.onNodeWithText("21").performClick()
        assertEquals(LocalDate(2026, 12, 21), clickedDay)
    }

    @Test
    fun `SummaryGrid renders multi-day event once across columns alongside single-day timed events`() {
        val workWeek = (1..5).map { dec20.plus(DatePeriod(days = it)) }
        val conference = allDaySpan(1, 10, LocalDate(2026, 12, 22), LocalDate(2026, 12, 24), "Dev Summit")
        val lunch =
            D.instance(
                id = 2,
                eventID = 11,
                date = LocalDate(2026, 12, 23),
                startHour = 12,
                endHour = 13,
                title = "Team Lunch",
            )
        var clicked: Instance? = null

        rule.setContent {
            Box(Modifier.size(411.dp, 400.dp)) {
                SummaryGrid(
                    context = context,
                    instances = listOf(conference, lunch),
                    vEventsByID = emptyMap(),
                    calendars = mapOf(D.PERSONAL.id to D.PERSONAL),
                    weekDays = workWeek,
                    onEventClick = { clicked = it },
                )
            }
        }

        rule.onAllNodesWithText("Dev Summit").assertCountEquals(1)
        rule.onNodeWithText("Dev Summit").assertIsDisplayed().performClick()
        assertEquals(conference, clicked)

        rule.onNodeWithText("Team Lunch").assertIsDisplayed().performClick()
        assertEquals(lunch, clicked)
    }
}
