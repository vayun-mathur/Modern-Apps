package com.vayunmathur.calendar.data
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import com.vayunmathur.library.log.Log
import androidx.core.database.getIntOrNull
import androidx.core.database.getStringOrNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.domain.parseIcalDurationMillis
import com.vayunmathur.calendar.domain.parseProviderRecurrenceDates
import com.vayunmathur.calendar.domain.safeTimeZone
import com.vayunmathur.calendar.domain.toIcalBasic
import com.vayunmathur.calendar.domain.toIcalUtcDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@Serializable
/**
 * A calendar event: epoch-millis timing, its calendar, recurrence rule and extra
 * dates, and reminder minutes before start.
 */
data class Event(
    val id: Long?,
    val calendarID: Long,
    val title: String,
    val description: String,
    val location: String,
    val color: Int?,
    // start and end are utc
    val start: Long,
    val end: Long,
    val timezone: String = "UTC",
    val allDay: Boolean,
    val rrule: RRule?,
    val exdate: List<LocalDate> = emptyList(),
    /**
     * Extra dates this event also happens on, beyond the pattern in [rrule]. RFC 5545 RDATE, which
     * is how "repeat on these specific days" is expressed without a pattern: [rrule] is then null
     * and the occurrences are the start date plus these.
     */
    val rdate: List<LocalDate> = emptyList(),
    val reminders: List<Int> = emptyList(), // minutes before start
) {

    /** RRULE and RDATE are independent ways to repeat, and either one makes this a series. */
    val isRecurring: Boolean get() = rrule != null || rdate.isNotEmpty()

    /** Copy with [date] removed from the extra repeat dates. */
    fun withoutRdate(date: LocalDate): Event = copy(rdate = rdate - date)

    /**
     * RFC 5545 RDATE column value for this event's extra dates, or null when empty so the
     * column is cleared. Timed occurrences use the UTC datetime form: a date alone would be
     * read back as midnight, putting the occurrence at the wrong time of day.
     */
    fun rdateColumnValue(): String? =
        rdate.takeIf { it.isNotEmpty() }?.joinToString(",") { date ->
            if (allDay) date.toIcalBasic()
            else date.toIcalUtcDateTime(startDateTimeDisplay.time, safeTimeZone(timezone))
        }

    /**
     * RFC 5545 EXDATE column value for this event's excluded dates, or null when empty so clearing
     * exdates clears the provider column instead of leaving stale exclusions behind.
     */
    fun exdateColumnValue(): String? =
        exdate.takeIf { it.isNotEmpty() }?.joinToString(",") { date ->
            if (allDay) date.toIcalBasic()
            else date.toIcalUtcDateTime(startDateTimeDisplay.time, safeTimeZone(timezone))
        }

    /** Zone wall times display in: UTC for all-day, the event zone otherwise. */
    private fun displayZone(): TimeZone =
        if (allDay) TimeZone.UTC else safeTimeZone(timezone)

    val startDateTimeDisplay: LocalDateTime
        get() = Instant.fromEpochMilliseconds(start).toLocalDateTime(displayZone())

    val endDateTimeDisplay: LocalDateTime
        get() = Instant.fromEpochMilliseconds(end).toLocalDateTime(displayZone())

    fun toContentValues(calendarId: Long): ContentValues {
        val tzObj = if (allDay) TimeZone.UTC else safeTimeZone(timezone)
        val tz = tzObj.id
        // All-day events follow RFC 5545: DTSTART/DTEND are aligned to midnight UTC and
        // DTEND is exclusive (the midnight after the last covered day). `end` is already
        // stored as that exclusive instant, so we only need to snap both ends to midnight.
        val dtstart = if (allDay) startDateTimeDisplay.date.atStartOfDayIn(tzObj).toEpochMilliseconds()
            else startDateTimeDisplay.toInstant(tzObj).toEpochMilliseconds()
        val dtendActual = if (allDay) endDateTimeDisplay.date.atStartOfDayIn(tzObj).toEpochMilliseconds()
            else endDateTimeDisplay.toInstant(tzObj).toEpochMilliseconds()
        return ContentValues().apply {
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description)
            put(CalendarContract.Events.EVENT_LOCATION, location)
            // A per-event colour outranks the calendar colour at render time
            // (SummaryEventItem/AgendaView prefer it, Instances expose it as
            // DISPLAY_COLOR). It must be written back on insert: operations
            // that create a new row from this event (a detached occurrence, a
            // split series) otherwise lose it and the copy renders under the
            // calendar colour instead. Colourless events leave the column
            // unset so they keep following their calendar's colour.
            color?.let { put(CalendarContract.Events.EVENT_COLOR, it) }
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.DTSTART, dtstart)
            if (isRecurring) {
                put(CalendarContract.Events.DTEND, null as Long?)
                val duration = (dtendActual - dtstart).coerceAtLeast(0L).milliseconds
                put(CalendarContract.Events.DURATION, duration.toIsoString())
                put(CalendarContract.Events.RRULE, rrule?.asString(startDateTimeDisplay.date, tzObj))
            } else {
                put(CalendarContract.Events.DTEND, dtendActual)
                put(CalendarContract.Events.DURATION, null as String?)
                put(CalendarContract.Events.RRULE, null as String?)
            }
            // Always written, including as null, so clearing the repeat also clears the dates.
            put(CalendarContract.Events.RDATE, rdateColumnValue())
            put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
            put(CalendarContract.Events.EVENT_TIMEZONE, tz)
            // Always written, including as null, so clearing exclusions clears the provider column.
            put(CalendarContract.Events.EXDATE, exdateColumnValue())
        }
    }

    /** Provider queries that load [Event] rows together with their reminders. */
    companion object {
        private const val MILLIS_PER_DAY = 86_400_000L

        private val EVENT_PROJECTION = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.CALENDAR_ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.EVENT_COLOR,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.EVENT_TIMEZONE,
            CalendarContract.Events.DELETED,
            CalendarContract.Events.RRULE,
            CalendarContract.Events.DURATION,
            CalendarContract.Events.EXDATE,
            CalendarContract.Events.RDATE,
        )

        private const val SELECTION_NON_DELETED =
            "${CalendarContract.Events.DELETED} IS NULL OR ${CalendarContract.Events.DELETED} = 0"

        fun getAllEvents(context: Context, includeReminders: Boolean = true): List<Event> =
            queryAllEventsOrNull(context, includeReminders) ?: emptyList()

        /**
         * Returns all non-deleted events from the provider, or `null` when the
         * provider returned a null cursor or threw (missing permission, locked
         * storage, provider error) so sync callers never mistake an unreadable
         * provider for an empty calendar. Pass `includeReminders = false` when
         * the caller does not inspect [Event.reminders] to skip the Reminders
         * table scan.
         */
        fun queryAllEventsOrNull(context: Context, includeReminders: Boolean = true): List<Event>? {
            val remindersByEvent = if (includeReminders) loadReminders(context) else emptyMap()
            return queryEventsCursorOrNull(
                context = context,
                selection = SELECTION_NON_DELETED,
                selectionArgs = null,
                remindersByEvent = remindersByEvent,
            )
        }

        /**
         * Queries events and (when [includeReminders] is true) reminders concurrently on
         * [Dispatchers.IO] so the two provider table scans overlap instead of serializing.
         */
        suspend fun queryAllEventsParallelOrNull(
            context: Context,
            includeReminders: Boolean = true,
        ): List<Event>? = coroutineScope {
            val remindersDeferred = if (includeReminders) {
                async(Dispatchers.IO) { loadReminders(context) }
            } else {
                null
            }
            val eventsDeferred = async(Dispatchers.IO) {
                queryEventsCursorOrNull(
                    context = context,
                    selection = SELECTION_NON_DELETED,
                    selectionArgs = null,
                    remindersByEvent = emptyMap(),
                )
            }
            val rawEvents = eventsDeferred.await() ?: run {
                remindersDeferred?.cancel()
                return@coroutineScope null
            }
            val remindersByEvent = remindersDeferred?.await().orEmpty()
            attachReminders(rawEvents, remindersByEvent)
        }

        /**
         * Loads a single non-deleted event by primary key, querying its reminders concurrently.
         * Returns `null` when the row is absent, deleted, untitled, or the provider fails.
         */
        suspend fun queryEventByIdParallel(
            context: Context,
            eventId: Long,
            includeReminders: Boolean = true,
        ): Event? = coroutineScope {
            val remindersDeferred = if (includeReminders) {
                async(Dispatchers.IO) { loadRemindersForEvent(context, eventId) }
            } else {
                null
            }
            val eventDeferred = async(Dispatchers.IO) {
                queryEventsCursorOrNull(
                    context = context,
                    selection = "${CalendarContract.Events._ID} = ?",
                    selectionArgs = arrayOf(eventId.toString()),
                    remindersByEvent = emptyMap(),
                )?.firstOrNull { it.id == eventId }
            }
            val event = eventDeferred.await() ?: run {
                remindersDeferred?.cancel()
                return@coroutineScope null
            }
            val reminders = remindersDeferred?.await().orEmpty()
            if (reminders.isEmpty()) event else event.copy(reminders = reminders.sorted())
        }

        private fun attachReminders(
            events: List<Event>,
            remindersByEvent: Map<Long, List<Int>>,
        ): List<Event> {
            if (remindersByEvent.isEmpty()) return events
            return events.map { ev ->
                val reminders = ev.id?.let { remindersByEvent[it] }
                if (reminders == null) ev else ev.copy(reminders = reminders.sorted())
            }
        }

        private fun queryEventsCursorOrNull(
            context: Context,
            selection: String?,
            selectionArgs: Array<String>?,
            remindersByEvent: Map<Long, List<Int>>,
        ): List<Event>? {
            val events = mutableListOf<Event>()
            val uri = CalendarContract.Events.CONTENT_URI
            return try {
                val cursor = context.contentResolver.query(
                    uri,
                    EVENT_PROJECTION,
                    selection,
                    selectionArgs,
                    null,
                ) ?: return null
                cursor.use { drainEvents(it, remindersByEvent, events) }
                events
            } catch (expected: Exception) {
                Log.error("Event", "Error querying events", expected)
                null
            }
        }

        /** Drains one query cursor into [events], skipping rows that fail to parse. */
        private fun drainEvents(
            cursor: android.database.Cursor,
            remindersByEvent: Map<Long, List<Int>>,
            events: MutableList<Event>,
        ) {
            val cols = EventRowColumns(cursor)
            val defaultZone = TimeZone.currentSystemDefault()
            val zoneCache = HashMap<String, TimeZone>()
            while (cursor.moveToNext()) {
                try {
                    readEventRow(cursor, cols, remindersByEvent, defaultZone, zoneCache)?.let { event ->
                        events.add(event)
                    }
                } catch (expected: Exception) {
                    Log.error("Event", "Error constructing event from cursor", expected)
                }
            }
        }

        /** Column indices for one [getAllEvents] query, resolved once per cursor. */
        private class EventRowColumns(c: android.database.Cursor) {
            val id = c.getColumnIndexOrThrow(CalendarContract.Events._ID)
            val cal = c.getColumnIndexOrThrow(CalendarContract.Events.CALENDAR_ID)
            val title = c.getColumnIndexOrThrow(CalendarContract.Events.TITLE)
            val desc = c.getColumnIndexOrThrow(CalendarContract.Events.DESCRIPTION)
            val loc = c.getColumnIndexOrThrow(CalendarContract.Events.EVENT_LOCATION)
            val color = c.getColumnIndexOrThrow(CalendarContract.Events.EVENT_COLOR)
            val start = c.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)
            val end = c.getColumnIndexOrThrow(CalendarContract.Events.DTEND)
            val allDay = c.getColumnIndexOrThrow(CalendarContract.Events.ALL_DAY)
            val tz = c.getColumnIndexOrThrow(CalendarContract.Events.EVENT_TIMEZONE)
            val deleted = c.getColumnIndexOrThrow(CalendarContract.Events.DELETED)
            val rrule = c.getColumnIndexOrThrow(CalendarContract.Events.RRULE)
            val duration = c.getColumnIndexOrThrow(CalendarContract.Events.DURATION)
            val exdate = c.getColumnIndexOrThrow(CalendarContract.Events.EXDATE)
            val rdate = c.getColumnIndexOrThrow(CalendarContract.Events.RDATE)
        }

        /** Reads one event row, or null when the row is deleted or untitled. */
        private fun readEventRow(
            c: android.database.Cursor,
            cols: EventRowColumns,
            remindersByEvent: Map<Long, List<Int>>,
            defaultZone: TimeZone,
            zoneCache: MutableMap<String, TimeZone>,
        ): Event? {
            if (c.getInt(cols.deleted) == 1) return null
            val title = c.getString(cols.title) ?: return null
            val id = c.getLong(cols.id)
            val calendarID = c.getLong(cols.cal)
            val description = c.getStringOrNull(cols.desc) ?: ""
            val location = c.getStringOrNull(cols.loc) ?: ""
            val color = c.getIntOrNull(cols.color)
            val start = c.getLong(cols.start)
            val allDay = c.getInt(cols.allDay) == 1
            // All-day instants are UTC-midnight wall dates: resolve the
            // stored zone in UTC so a legacy local-zone row cannot shift
            // the parsed RRULE/EXDATE/RDATE days across midnight.
            val tz = if (allDay) {
                TimeZone.UTC
            } else {
                val rawTz = c.getStringOrNull(cols.tz)
                if (rawTz.isNullOrEmpty()) {
                    defaultZone
                } else {
                    zoneCache.getOrPut(rawTz) {
                        runCatching { TimeZone.of(rawTz) }.getOrDefault(defaultZone)
                    }
                }
            }
            val end = resolveEndMillis(c, cols, start, allDay)
            val rrule = c.getStringOrNull(cols.rrule)
                ?.takeIf { it.isNotBlank() }
                ?.let { RRule.parse(it, tz) }
            val exdate = c.getStringOrNull(cols.exdate)
                ?.takeIf { it.isNotBlank() }
                ?.let { parseExdates(it, tz) }
                ?: emptyList()
            val rdate = c.getStringOrNull(cols.rdate)
                ?.takeIf { it.isNotBlank() }
                ?.let { parseRdates(it, tz) }
                ?: emptyList()
            return Event(
                id,
                calendarID,
                title,
                description,
                location,
                color,
                start,
                end,
                tz.id,
                allDay,
                rrule,
                exdate,
                rdate,
                remindersByEvent[id]?.sorted() ?: emptyList(),
            )
        }

        /** End millis, falling back to start + DURATION when the provider left DTEND at 0. */
        private fun resolveEndMillis(
            c: android.database.Cursor,
            cols: EventRowColumns,
            start: Long,
            allDay: Boolean,
        ): Long {
            val end = c.getLong(cols.end)
            if (end != 0L) return end
            val raw = c.getStringOrNull(cols.duration)
            if (raw == null) {
                return if (allDay) start + MILLIS_PER_DAY else start
            }
            val durationMillis = parseIcalDurationMillis(raw)?.coerceAtLeast(0L) ?: 0L
            return start + durationMillis
        }

        /**
         * EXDATE values are RFC 5545 dates or datetimes (optionally prefixed with TZID=/VALUE=DATE:
         * or Android RecurrenceSet's `<tzid>;`), resolved in the event's own zone.
         */
        private fun parseExdates(exdateStr: String?, tz: TimeZone): List<LocalDate> =
            parseProviderRecurrenceDates(exdateStr, tz)

        /** RDATE values, tolerating parameter/tzid prefixes and multi-line provider entries. */
        private fun parseRdates(rdateStr: String?, tz: TimeZone): List<LocalDate> =
            parseProviderRecurrenceDates(rdateStr, tz)

        /**
         * Load every reminder in one query and group by event id, avoiding an
         * N+1 lookup per event. Returns event id -> list of minutes-before.
         */
        private fun loadReminders(context: Context): Map<Long, List<Int>> {
            val map = HashMap<Long, MutableList<Int>>()
            runCatching {
                context.contentResolver.query(
                    CalendarContract.Reminders.CONTENT_URI,
                    arrayOf(CalendarContract.Reminders.EVENT_ID, CalendarContract.Reminders.MINUTES),
                    null, null, null,
                )?.use { c ->
                    val eIdx = c.getColumnIndexOrThrow(CalendarContract.Reminders.EVENT_ID)
                    val mIdx = c.getColumnIndexOrThrow(CalendarContract.Reminders.MINUTES)
                    while (c.moveToNext()) {
                        val minutes = c.getInt(mIdx).let { if (it < 0) 0 else it }
                        map.getOrPut(c.getLong(eIdx)) { mutableListOf() }.add(minutes)
                    }
                }
            }.onFailure { Log.error("Event", "Error querying reminders", it) }
            return map
        }

        /** Load reminders for a single [eventId] via indexed `EVENT_ID = ?` lookup. */
        private fun loadRemindersForEvent(context: Context, eventId: Long): List<Int> {
            val list = mutableListOf<Int>()
            runCatching {
                context.contentResolver.query(
                    CalendarContract.Reminders.CONTENT_URI,
                    arrayOf(CalendarContract.Reminders.EVENT_ID, CalendarContract.Reminders.MINUTES),
                    "${CalendarContract.Reminders.EVENT_ID} = ?",
                    arrayOf(eventId.toString()),
                    null,
                )?.use { c ->
                    val eIdx = c.getColumnIndexOrThrow(CalendarContract.Reminders.EVENT_ID)
                    val mIdx = c.getColumnIndexOrThrow(CalendarContract.Reminders.MINUTES)
                    while (c.moveToNext()) {
                        if (c.getLong(eIdx) != eventId) continue
                        val minutes = c.getInt(mIdx).let { if (it < 0) 0 else it }
                        list.add(minutes)
                    }
                }
            }.onFailure { Log.error("Event", "Error querying reminders for event $eventId", it) }
            return list
        }
    }
}
