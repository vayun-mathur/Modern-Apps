package com.vayunmathur.calendar.ui

import com.vayunmathur.calendar.domain.wearAllDayLastDate
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import kotlinx.datetime.toLocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Instant

/** Locale-aware short month+day label (e.g. "Nov 25" in en-US, "25 Nov" in en-GB). */
fun formatWearDay(date: LocalDate, locale: Locale = Locale.getDefault()): String =
    runCatching { DateString.monthDayShort(date, locale) }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: DateTimeFormatter.ofPattern("MMM d", locale).format(date.toJavaLocalDate())

private fun formatWearClockTime(
    time: LocalTime,
    is24Hour: Boolean,
    locale: Locale,
): String =
    runCatching { DateString.time(time, is24Hour, locale) }
        .getOrElse {
            val pattern = if (is24Hour) "HH:mm" else "h:mm a"
            DateTimeFormatter.ofPattern(pattern, locale).format(time.toJavaLocalTime())
        }

/** "All day" or locale/12-24h formatted start time for one event in [zone]. */
fun formatWearEventTime(
    event: WearCalendarEvent,
    zone: TimeZone,
    is24Hour: Boolean = false,
    locale: Locale = Locale.getDefault(),
    allDayLabel: String = "All day",
): String {
    if (event.allDay) return allDayLabel
    val local = Instant.fromEpochMilliseconds(event.startMillis).toLocalDateTime(zone).time
    return formatWearClockTime(local, is24Hour, locale)
}

/**
 * Agenda row time/range label:
 * - Single-day all-day: "All day"
 * - Multi-day all-day: "Nov 25 – Nov 27 · All day"
 * - Same-day timed: "2:30 PM – 3:30 PM" (or "14:30 – 15:30" in 24h)
 * - Zero-duration timed: "2:30 PM"
 * - Multi-day timed: "9:00 PM – Nov 26 2:00 AM"
 */
fun formatWearEventTimeRange(
    event: WearCalendarEvent,
    zone: TimeZone,
    is24Hour: Boolean = false,
    locale: Locale = Locale.getDefault(),
    allDayLabel: String = "All day",
): String {
    if (event.allDay) {
        val startDate = Instant.fromEpochMilliseconds(event.startMillis).toLocalDateTime(TimeZone.UTC).date
        val lastDate = wearAllDayLastDate(event)
        return if (lastDate > startDate) {
            "${formatWearDay(startDate, locale)} – ${formatWearDay(lastDate, locale)} · $allDayLabel"
        } else {
            allDayLabel
        }
    }
    val startLocal = Instant.fromEpochMilliseconds(event.startMillis).toLocalDateTime(zone)
    val startTime = formatWearClockTime(startLocal.time, is24Hour, locale)
    if (event.endMillis <= event.startMillis) return startTime
    val endLocal = Instant.fromEpochMilliseconds(event.endMillis).toLocalDateTime(zone)
    val endTime = formatWearClockTime(endLocal.time, is24Hour, locale)
    return if (startLocal.date == endLocal.date) {
        "$startTime – $endTime"
    } else {
        "$startTime – ${formatWearDay(endLocal.date, locale)} $endTime"
    }
}

/**
 * Event detail schedule line with explicit start (and end when multi-day) dates:
 * - Single-day all-day: "Nov 25 · All day"
 * - Multi-day all-day: "Nov 25 – Nov 27 · All day"
 * - Same-day timed: "Nov 25 · 2:30 PM – 3:30 PM"
 * - Zero-duration timed: "Nov 25 · 2:30 PM"
 * - Multi-day timed: "Nov 25 9:00 PM – Nov 26 2:00 AM"
 */
fun formatWearEventDetailSchedule(
    event: WearCalendarEvent,
    zone: TimeZone,
    is24Hour: Boolean = false,
    locale: Locale = Locale.getDefault(),
    allDayLabel: String = "All day",
): String {
    if (event.allDay) {
        val startDate = Instant.fromEpochMilliseconds(event.startMillis).toLocalDateTime(TimeZone.UTC).date
        val lastDate = wearAllDayLastDate(event)
        return if (lastDate > startDate) {
            "${formatWearDay(startDate, locale)} – ${formatWearDay(lastDate, locale)} · $allDayLabel"
        } else {
            "${formatWearDay(startDate, locale)} · $allDayLabel"
        }
    }
    val startLocal = Instant.fromEpochMilliseconds(event.startMillis).toLocalDateTime(zone)
    val startDay = formatWearDay(startLocal.date, locale)
    val startTime = formatWearClockTime(startLocal.time, is24Hour, locale)
    if (event.endMillis <= event.startMillis) return "$startDay · $startTime"
    val endLocal = Instant.fromEpochMilliseconds(event.endMillis).toLocalDateTime(zone)
    val endTime = formatWearClockTime(endLocal.time, is24Hour, locale)
    return if (startLocal.date == endLocal.date) {
        "$startDay · $startTime – $endTime"
    } else {
        "$startDay $startTime – ${formatWearDay(endLocal.date, locale)} $endTime"
    }
}
