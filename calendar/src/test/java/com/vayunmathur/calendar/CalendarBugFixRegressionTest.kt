package com.vayunmathur.calendar

import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.domain.RecurrenceParams
import com.vayunmathur.calendar.domain.initialRouteDateTimes
import com.vayunmathur.calendar.domain.parseIcalDurationMillis
import com.vayunmathur.calendar.domain.parseProviderRecurrenceDates
import com.vayunmathur.calendar.domain.shiftEndPreservingDuration
import com.vayunmathur.calendar.domain.wearAgenda
import com.vayunmathur.calendar.domain.writeIcs
import com.vayunmathur.calendar.ui.applyRecurrenceOverride
import com.vayunmathur.calendar.ui.dialogs.buildRecurrenceRule
import com.vayunmathur.calendar.ui.extractTZID
import com.vayunmathur.calendar.ui.instanceQueryRange
import com.vayunmathur.calendar.ui.parseICSFile
import com.vayunmathur.calendar.ui.parseICSTime
import com.vayunmathur.calendar.ui.parseTriggerMinutesBefore
import com.vayunmathur.calendar.ui.tryParseDurationMillis
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.Json
import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure JVM regression tests for calendar domain, ICS, DST, recurrence, and Wear ordering fixes. */
class CalendarBugFixRegressionTest {

    private fun parseIcs(vararg blocks: List<String>): List<Event> = parseICSFile(
        (
            listOf("BEGIN:VCALENDAR", "VERSION:2.0") +
                blocks.flatMap { listOf("BEGIN:VEVENT") + it + listOf("END:VEVENT") } +
                listOf("END:VCALENDAR")
            ).joinToString("\r\n").byteInputStream(),
    )

    @Test
    fun `ics VALUE=DATE-TIME is parsed as timed event and not dropped as all-day`() {
        val (startMs, allDay, tz) = parseICSTime("DTSTART;VALUE=DATE-TIME", "20260501T090000Z")
        assertNotNull(startMs)
        assertFalse(allDay)
        assertEquals("UTC", tz)

        val events = parseIcs(
            listOf(
                "UID:dt-1",
                "SUMMARY:Timed With Explicit Value Param",
                "DTSTART;VALUE=DATE-TIME:20260501T090000Z",
                "DTEND;VALUE=DATE-TIME:20260501T100000Z",
                "RRULE:FREQ=DAILY;COUNT=5",
                "EXDATE;VALUE=DATE-TIME:20260502T090000Z",
            ),
        )
        assertEquals(1, events.size)
        assertFalse(events[0].allDay)
        assertEquals(listOf(LocalDate(2026, 5, 2)), events[0].exdate)
    }

    @Test
    fun `ics quoted TZID and colons inside quoted parameter values parse cleanly`() {
        assertEquals("America/New_York", extractTZID("DTSTART;TZID=\"America/New_York\""))
        assertEquals("GMT+05:30", extractTZID("DTSTART;TZID=\"GMT+05:30\""))

        val events = parseIcs(
            listOf(
                "UID:quoted-1",
                "SUMMARY;ALTREP=\"https://example.com/event/1\":Board Sync",
                "DTSTART;TZID=\"America/New_York\":20260501T090000",
                "DTEND;TZID=\"America/New_York\":20260501T100000",
            ),
        )
        assertEquals(1, events.size)
        assertEquals("Board Sync", events[0].title)
        assertEquals("America/New_York", events[0].timezone)
    }

    @Test
    fun `rfc5545 week durations and android provider compact seconds durations parse`() {
        val dayMs = 86_400_000L
        assertEquals(7 * dayMs, parseIcalDurationMillis("P1W"))
        assertEquals(-14 * dayMs, parseIcalDurationMillis("-P2W"))
        assertEquals(3_600_000L, parseIcalDurationMillis("P3600S"))
        assertEquals(1_000L + 7 * dayMs, tryParseDurationMillis("P1W", 1_000L))
        assertEquals(10_080, parseTriggerMinutesBefore("-P1W"))
        assertEquals(20_160, parseTriggerMinutesBefore("-P2W"))
        assertNull(parseIcalDurationMillis("P"))
        assertNull(parseIcalDurationMillis("PT"))
    }

    @Test
    fun `ics recurrence override appearing before master series folds without leaving ghost`() {
        val events = parseIcs(
            listOf(
                "UID:out-of-order",
                "SUMMARY:Standup Moved",
                "DTSTART:20260502T110000Z",
                "DTEND:20260502T113000Z",
                "RECURRENCE-ID:20260502T090000Z",
            ),
            listOf(
                "UID:out-of-order",
                "SUMMARY:Standup",
                "DTSTART:20260501T090000Z",
                "DTEND:20260501T093000Z",
                "RRULE:FREQ=DAILY;COUNT=5",
            ),
        )
        assertEquals(2, events.size)
        val series = events.single { it.isRecurring }
        val moved = events.single { !it.isRecurring }
        assertEquals(listOf(LocalDate(2026, 5, 2)), series.exdate)
        assertEquals("Standup Moved", moved.title)
    }

    @Test
    fun `uid-less override does not falsely match unrelated uid-less recurring series`() {
        val series = CalendarTestData.event(
            id = null,
            title = "NoUidSeries",
            rrule = RRule.EveryXDays(1, RRule.EndCondition.Count(5)),
        ).copy(id = null)
        val override = series.copy(title = "NoUidOverride")
        val events = mutableListOf(series)
        applyRecurrenceOverride(events, override, LocalDate(2026, 3, 10), emptyMap())
        assertEquals(2, events.size)
        assertTrue(events[0].exdate.isEmpty())
    }

    @Test
    fun `unclosed VALARM inside VEVENT does not swallow END VEVENT`() {
        val ics = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "BEGIN:VEVENT",
            "UID:alarm-unclosed",
            "SUMMARY:Survived",
            "DTSTART:20260501T090000Z",
            "DTEND:20260501T100000Z",
            "BEGIN:VALARM",
            "ACTION:DISPLAY",
            "TRIGGER:-P1W",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n")
        val events = parseICSFile(ics.byteInputStream())
        assertEquals(1, events.size)
        assertEquals("Survived", events[0].title)
        assertEquals(listOf(10_080), events[0].reminders)
    }

    @Test
    fun `rrule parse tolerates trailing semicolon and lowercase prefix`() {
        val trailing = RRule.parse("FREQ=DAILY;COUNT=5;", TimeZone.UTC)
        assertTrue(trailing is RRule.EveryXDays)
        assertEquals(RRule.EndCondition.Count(5), trailing.endCondition)

        val lowerPrefix = RRule.parse("rrule:FREQ=WEEKLY;BYDAY=MO,FR;", TimeZone.UTC)
        assertTrue(lowerPrefix is RRule.EveryXWeeks)
        assertEquals(2, lowerPrefix.daysOfWeek.size)
    }

    @Test
    fun `switching monthly ordinal rule to daily does not leak BYDAY`() {
        val monthly = RRule.parse("FREQ=MONTHLY;INTERVAL=1;BYDAY=2TU", TimeZone.UTC)!!
        val params = RecurrenceParams.fromRRule(monthly)!!
        val built = buildRecurrenceRule(
            freq = "days",
            interval = 1,
            endCondition = RRule.EndCondition.Never,
            daysOfWeek = emptyList(),
            monthlyOption = 0,
            yearlyOption = 0,
            startDate = LocalDate(2026, 3, 10),
            initial = params,
        )
        assertEquals("FREQ=DAILY;INTERVAL=1", built.asString(LocalDate(2026, 3, 10), TimeZone.UTC))
    }

    @Test
    fun `provider recurrence dates parse TZID VALUE=DATE android semicolon and multiline entries`() {
        val ny = TimeZone.of("America/New_York")
        val raw = listOf(
            "TZID=America/New_York:20260704T220000,20260705T220000",
            "VALUE=DATE:20260706",
            "America/New_York;20260707T220000",
            "20260709T020000Z", // 22:00 on July 8 in America/New_York
        ).joinToString("\n")
        assertEquals(
            listOf(
                LocalDate(2026, 7, 4),
                LocalDate(2026, 7, 5),
                LocalDate(2026, 7, 6),
                LocalDate(2026, 7, 7),
                LocalDate(2026, 7, 8),
            ),
            parseProviderRecurrenceDates(raw, ny),
        )
    }

    @Test
    fun `wearAgenda sorts upcoming by watch local date even when all-day UTC precedes late timed event`() {
        val la = TimeZone.of("America/Los_Angeles")
        // Now: 2026-06-01 12:00 PDT
        val now = LocalDateTime(2026, 6, 1, 12, 0).toInstant(la).toEpochMilliseconds()
        // Late evening June 2 PDT: 23:00 PDT = 2026-06-03T06:00:00Z
        val june2LateStart = LocalDateTime(2026, 6, 2, 23, 0).toInstant(la).toEpochMilliseconds()
        val june2LateEnd = june2LateStart + 3_600_000L
        // All-day June 3: 2026-06-03T00:00:00Z (earlier startMillis than june2LateStart!)
        val june3AllDayStart = LocalDate(2026, 6, 3).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        val june3AllDayEnd = LocalDate(2026, 6, 4).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

        val snapshot = WearCalendarSnapshot(
            generatedAtMillis = now,
            events = listOf(
                WearCalendarEvent(
                    eventId = 2L,
                    title = "June 3 All-day",
                    startMillis = june3AllDayStart,
                    endMillis = june3AllDayEnd,
                    allDay = true,
                ),
                WearCalendarEvent(
                    eventId = 1L,
                    title = "June 2 Late",
                    startMillis = june2LateStart,
                    endMillis = june2LateEnd,
                    allDay = false,
                ),
            ),
        )
        val agenda = wearAgenda(snapshot, now, la)
        assertEquals(listOf(1L, 2L), agenda.upcoming.map { it.eventId })
    }

    @Test
    fun `instanceQueryRange covers UTC midnight all-day start west of UTC`() {
        val la = TimeZone.of("America/Los_Angeles")
        val day = LocalDate(2026, 6, 15)
        val (queryStart, queryEnd) = instanceQueryRange(day, day, la)
        val utcMidnight = day.atStartOfDayIn(TimeZone.UTC)
        assertTrue(queryStart <= utcMidnight, "queryStart=$queryStart must be <= $utcMidnight")
        assertTrue(queryEnd >= day.atStartOfDayIn(la))
    }

    @Test
    fun `all-day start shift across DST preserves calendar day span`() {
        // 2026-03-08 is US Spring Forward (23h day in America/Los_Angeles).
        val (newEndDate, _) = shiftEndPreservingDuration(
            allDay = true,
            oldStartDate = LocalDate(2026, 3, 8),
            oldStartTime = LocalTime(0, 0),
            oldEndDate = LocalDate(2026, 3, 9),
            oldEndTime = LocalTime(0, 0),
            newStartDate = LocalDate(2026, 3, 10),
            newStartTime = LocalTime(0, 0),
            timezone = "America/Los_Angeles",
        )
        assertEquals(LocalDate(2026, 3, 11), newEndDate)
    }

    @Test
    fun `initialRouteDateTimes resolves all-day insert extras in UTC with inclusive end`() {
        val la = TimeZone.of("America/Los_Angeles")
        val beginUtc = LocalDate(2026, 6, 15).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        val endUtc = LocalDate(2026, 6, 17).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        val (beginLdt, endLdt) = initialRouteDateTimes(beginUtc, endUtc, allDay = true, systemZone = la)
        assertEquals(LocalDate(2026, 6, 15), beginLdt?.date)
        assertEquals(LocalDate(2026, 6, 16), endLdt?.date)
    }

    @Test
    fun `unrecognized timezone on event does not crash display or ICS export`() {
        val badTzEvent = CalendarTestData.event(title = "LegacyTZ").copy(timezone = "Not/A_Zone")
        assertNotNull(badTzEvent.startDateTimeDisplay)
        val out = StringWriter()
        writeIcs(listOf(badTzEvent), out, now = 0L)
        assertTrue(out.toString().contains("SUMMARY:LegacyTZ"))
    }

    @Test
    fun `RecurrenceDialog route is serializable`() {
        val route = Route.EditEvent.RecurrenceDialog(
            key = "rec",
            startDate = LocalDate(2026, 3, 9),
            initial = RecurrenceParams(freq = "days", interval = 2),
            initialDates = listOf(LocalDate(2026, 3, 12)),
        )
        val encoded = Json.encodeToString(Route.EditEvent.RecurrenceDialog.serializer(), route)
        val decoded = Json.decodeFromString(Route.EditEvent.RecurrenceDialog.serializer(), encoded)
        assertEquals(route, decoded)
    }
}
