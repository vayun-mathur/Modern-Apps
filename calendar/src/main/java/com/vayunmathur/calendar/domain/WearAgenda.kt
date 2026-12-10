package com.vayunmathur.calendar.domain

import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Events split for the watch's two list sections. */
data class WearAgenda(
    val today: List<WearCalendarEvent>,
    val upcoming: List<WearCalendarEvent>,
)

/**
 * Splits [snapshot] into today's agenda and everything after it, in the
 * watch's own time zone. Events already over are dropped (a multi-day event
 * still running counts as today's). Zero-duration timed events starting at or
 * after [nowMillis] stay live until [nowMillis] advances past them. Pure so the
 * section logic is unit-tested without a device.
 */
fun wearAgenda(snapshot: WearCalendarSnapshot, nowMillis: Long, zone: TimeZone): WearAgenda {
    val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
    fun startDate(event: WearCalendarEvent): LocalDate =
        Instant.fromEpochMilliseconds(event.startMillis)
            .toLocalDateTime(if (event.allDay) TimeZone.UTC else zone).date
    // Timed events are live until their end instant (zero-duration events stay
    // live at their exact start instant). All-day events carry UTC-midnight
    // bounds, so instant liveness would drop them partway through their local
    // day west of UTC (and linger past it east of UTC): they are live by date
    // instead, for their whole local day.
    val live = snapshot.events.filter { event ->
        if (event.allDay) {
            wearAllDayLastDate(event) >= today
        } else {
            event.endMillis > nowMillis ||
                (event.endMillis == event.startMillis && event.startMillis >= nowMillis)
        }
    }
    // Sort by display day in the watch's own zone first, then all-day ahead of
    // timed, then start instant: a raw startMillis sort puts an all-day event on
    // day N+1 (00:00Z) ahead of a late-evening timed event on day N west of UTC.
    val order = compareBy<WearCalendarEvent>(
        { startDate(it) },
        { if (it.allDay) 0 else 1 },
        { it.startMillis },
        { it.eventId },
    )
    return WearAgenda(
        today = live.filter { startDate(it) <= today }.sortedWith(order),
        upcoming = live.filter { startDate(it) > today }.sortedWith(order),
    )
}

/**
 * Inclusive last calendar date an all-day event covers in UTC wall dates:
 * an end at UTC midnight (or at the same wall time as start, e.g. an exact
 * 24-hour exclusive span) belongs to the previous day, mirroring RFC 5545 and
 * the phone's span-day rule. A zero-duration event still covers its start day.
 */
fun wearAllDayLastDate(event: WearCalendarEvent): LocalDate {
    val start = Instant.fromEpochMilliseconds(event.startMillis).toLocalDateTime(TimeZone.UTC)
    val end = Instant.fromEpochMilliseconds(event.endMillis).toLocalDateTime(TimeZone.UTC)
    val endDate = if (end.time == LocalTime(0, 0) || end.time == start.time) {
        end.date - DatePeriod(days = 1)
    } else {
        end.date
    }
    return if (endDate < start.date) start.date else endDate
}

/** Day label for grouping upcoming events, e.g. the date an event starts on. */
fun wearEventDay(event: WearCalendarEvent, zone: TimeZone): LocalDate =
    Instant.fromEpochMilliseconds(event.startMillis)
        .toLocalDateTime(if (event.allDay) TimeZone.UTC else zone).date
