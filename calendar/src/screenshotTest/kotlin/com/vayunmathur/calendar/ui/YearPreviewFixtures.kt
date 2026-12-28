package com.vayunmathur.calendar.ui

import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus

internal fun allDayPreviewEvent(
    id: Long,
    calendar: Calendar,
    title: String,
    start: LocalDate,
    days: Int = 1,
): Event =
    Event(
        id = id,
        calendarID = calendar.id,
        title = title,
        description = "",
        location = "",
        color = null,
        start = start.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
        end = start.plus(DatePeriod(days = days)).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
        timezone = TimeZone.UTC.id,
        allDay = true,
        rrule = null,
    )

internal fun buildYearPreviewEvents(
    baseEvents: List<Event>,
    personal: Calendar,
    work: Calendar,
    holidays: Calendar,
): List<Event> =
    baseEvents +
        listOf(
            allDayPreviewEvent(10, holidays, "New Year's Day", LocalDate(2026, 1, 1)),
            allDayPreviewEvent(11, work, "Q1 Planning", LocalDate(2026, 1, 12), 3),
            allDayPreviewEvent(12, holidays, "MLK Day", LocalDate(2026, 1, 19)),
            allDayPreviewEvent(13, personal, "Ski weekend", LocalDate(2026, 1, 24), 2),
            allDayPreviewEvent(14, personal, "Valentine's dinner", LocalDate(2026, 2, 14)),
            allDayPreviewEvent(15, holidays, "Presidents' Day", LocalDate(2026, 2, 16)),
            allDayPreviewEvent(16, work, "Design sprint", LocalDate(2026, 2, 23), 3),
            allDayPreviewEvent(17, holidays, "Spring equinox", LocalDate(2026, 3, 20)),
            allDayPreviewEvent(18, work, "Release week", LocalDate(2026, 3, 23), 4),
            allDayPreviewEvent(19, holidays, "Company holiday", LocalDate(2026, 3, 9)),
            allDayPreviewEvent(20, personal, "Spring break", LocalDate(2026, 4, 6), 5),
            allDayPreviewEvent(21, work, "Board review", LocalDate(2026, 4, 16), 2),
            allDayPreviewEvent(22, work, "Summit", LocalDate(2026, 5, 4), 3),
            allDayPreviewEvent(23, personal, "Mother's Day", LocalDate(2026, 5, 10)),
            allDayPreviewEvent(24, holidays, "Memorial Day", LocalDate(2026, 5, 25)),
            allDayPreviewEvent(25, work, "Hackathon", LocalDate(2026, 6, 8), 2),
            allDayPreviewEvent(26, holidays, "Juneteenth", LocalDate(2026, 6, 19)),
            allDayPreviewEvent(27, personal, "Beach trip", LocalDate(2026, 6, 20), 4),
            allDayPreviewEvent(28, holidays, "Independence Day", LocalDate(2026, 7, 4)),
            allDayPreviewEvent(29, personal, "Summer camp", LocalDate(2026, 7, 13), 5),
            allDayPreviewEvent(30, work, "Mid-year review", LocalDate(2026, 7, 22), 2),
            allDayPreviewEvent(31, personal, "Road trip", LocalDate(2026, 8, 7), 4),
            allDayPreviewEvent(32, work, "Offsite", LocalDate(2026, 8, 18), 3),
            allDayPreviewEvent(33, holidays, "Labor Day", LocalDate(2026, 9, 7)),
            allDayPreviewEvent(34, work, "Product launch", LocalDate(2026, 9, 15), 2),
            allDayPreviewEvent(35, personal, "Autumn festival", LocalDate(2026, 9, 26), 2),
            allDayPreviewEvent(36, holidays, "Indigenous Peoples' Day", LocalDate(2026, 10, 12)),
            allDayPreviewEvent(37, work, "Annual conference", LocalDate(2026, 10, 19), 4),
            allDayPreviewEvent(38, personal, "Halloween", LocalDate(2026, 10, 31)),
            allDayPreviewEvent(39, holidays, "Veterans Day", LocalDate(2026, 11, 11)),
            allDayPreviewEvent(40, work, "Q4 Freeze", LocalDate(2026, 11, 16), 2),
            allDayPreviewEvent(41, holidays, "Thanksgiving", LocalDate(2026, 11, 26), 2),
            allDayPreviewEvent(42, personal, "Family visit", LocalDate(2026, 11, 26), 4),
            allDayPreviewEvent(43, work, "Year-end wrap", LocalDate(2026, 12, 10), 2),
            allDayPreviewEvent(44, holidays, "Christmas", LocalDate(2026, 12, 25)),
            allDayPreviewEvent(45, personal, "Winter holiday", LocalDate(2026, 12, 24), 5),
        )
