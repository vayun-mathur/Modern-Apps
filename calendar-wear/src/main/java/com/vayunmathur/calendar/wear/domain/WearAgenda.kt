package com.vayunmathur.calendar.wear.domain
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
 * still running counts as today's). Pure so the section logic is unit-tested
 * without a device.
 */
fun wearAgenda(snapshot: WearCalendarSnapshot, nowMillis: Long, zone: TimeZone): WearAgenda {
    val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
    fun startDate(event: WearCalendarEvent): LocalDate =
        Instant.fromEpochMilliseconds(event.startMillis)
            .toLocalDateTime(if (event.allDay) TimeZone.UTC else zone).date
    // Last day an all-day event covers, in its UTC wall dates: an end exactly
    // at midnight belongs to the previous day, mirroring the phone's span-day
    // rule. A zero-duration event at midnight still covers its start day.
    fun lastDate(event: WearCalendarEvent): LocalDate {
        val end = Instant.fromEpochMilliseconds(event.endMillis).toLocalDateTime(TimeZone.UTC)
        val endDate = if (end.time == LocalTime(0, 0)) end.date - DatePeriod(days = 1) else end.date
        val start = startDate(event)
        return if (endDate < start) start else endDate
    }
    // Timed events are live until their end instant. All-day events carry
    // UTC-midnight bounds, so instant liveness would drop them partway through
    // their local day west of UTC (and linger past it east of UTC): they are
    // live by date instead, for their whole local day.
    val live = snapshot.events.filter { event ->
        if (event.allDay) lastDate(event) >= today else event.endMillis > nowMillis
    }
    return WearAgenda(
        today = live.filter { startDate(it) <= today },
        upcoming = live.filter { startDate(it) > today },
    )
}

/** Day label for grouping upcoming events, e.g. the date an event starts on. */
fun wearEventDay(event: WearCalendarEvent, zone: TimeZone): LocalDate =
    Instant.fromEpochMilliseconds(event.startMillis)
        .toLocalDateTime(if (event.allDay) TimeZone.UTC else zone).date
