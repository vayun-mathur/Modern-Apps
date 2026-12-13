package com.vayunmathur.calendar.platform

import android.content.ContentResolver
import android.content.ContentValues
import android.provider.CalendarContract
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.domain.safeTimeZone
import com.vayunmathur.calendar.domain.toIcalBasic
import com.vayunmathur.calendar.domain.toIcalUtcDateTime
import com.vayunmathur.library.log.Log
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Filters provider [instances] to visible calendars. While full events are still loading
 * ([eventsById] is null), filters directly via [Instance.calendarID] against [calendarVisibility];
 * once full events have loaded, also requires the parent event to exist so stale sync-deleted
 * rows are dropped.
 */
internal fun filterVisibleInstances(
    instances: List<Instance>,
    calendarVisibility: Map<Long, Boolean>,
    eventsById: Map<Long?, Event>?,
): List<Instance> =
    instances.filter { instance ->
        if (eventsById != null) {
            val event = eventsById[instance.eventID] ?: return@filter false
            val calendarId = instance.calendarID ?: event.calendarID
            calendarVisibility[calendarId] ?: true
        } else {
            val calendarId = instance.calendarID ?: return@filter false
            calendarVisibility[calendarId] ?: true
        }
    }

/**
 * Builds the [ContentValues] update that excludes the single occurrence at [instanceBeginTime]
 * from recurring [event] (either stripping an RDATE or appending an EXDATE).
 */
internal fun buildDeleteOccurrenceValues(
    event: Event,
    instanceBeginTime: Long,
): ContentValues {
    val zone = if (event.allDay) TimeZone.UTC else safeTimeZone(event.timezone)
    val instanceDate =
        Instant
            .fromEpochMilliseconds(instanceBeginTime)
            .toLocalDateTime(zone)
            .date
    if (event.rdate.contains(instanceDate)) {
        val updated = event.withoutRdate(instanceDate)
        return if (updated.isRecurring) {
            ContentValues().apply {
                put(CalendarContract.Events.RDATE, updated.rdateColumnValue())
            }
        } else {
            // That was the last extra date: the event is a one-off now, so
            // write the full row. A column-only RDATE clear would leave the
            // recurring row's DTEND=null/DURATION behind, and a
            // non-recurring event without DTEND expands to no instances -
            // the remaining event would vanish from every view.
            updated.toContentValues(updated.calendarID)
        }
    }
    // Timed occurrences need the datetime form; a date-only EXDATE is ignored
    // by the provider for timed events and the delete silently no-ops.
    val exdateStr =
        (event.exdate + instanceDate).distinct().joinToString(",") { date ->
            if (event.allDay) {
                date.toIcalBasic()
            } else {
                date.toIcalUtcDateTime(event.startDateTimeDisplay.time, zone)
            }
        }
    return ContentValues().apply {
        put(CalendarContract.Events.EXDATE, exdateStr)
    }
}

/** Replace all reminders for [eventId] with [reminders] (minutes before start). */
internal fun ContentResolver.writeReminders(
    eventId: Long,
    reminders: List<Int>,
) {
    try {
        delete(
            CalendarContract.Reminders.CONTENT_URI,
            "${CalendarContract.Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString()),
        )
        reminders.distinct().forEach { minutes ->
            insert(
                CalendarContract.Reminders.CONTENT_URI,
                ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, eventId)
                    put(CalendarContract.Reminders.MINUTES, minutes)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                },
            )
        }
    } catch (expected: Exception) {
        Log.error("CalendarViewModel", "Error writing reminders", expected)
    }
}
