package com.vayunmathur.calendar.domain

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.DateTimeComponents
import kotlinx.datetime.format.char
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

// Full yyyyMMdd'T'HHmmssZ pattern (ISO_BASIC handles 'Z' or '+HHmm').
val BasicIsoInstantFormat = DateTimeComponents.Format {
    year(); monthNumber(); day()
    char('T')
    hour(); minute(); second()
    offset(UtcOffset.Formats.ISO_BASIC)
}

// Date-only yyyyMMdd (RFC 5545 basic date).
val AllDayFormat = LocalDate.Format {
    year(); monthNumber(); day()
}

/** RFC 5545 basic date string (YYYYMMDD) for this date. */
fun LocalDate.toIcalBasic(): String = format(AllDayFormat)

// UTC datetime yyyyMMdd'T'HHmmss'Z'.
private val UtcBasicDateTimeFormat = LocalDateTime.Format {
    year(); monthNumber(); day()
    char('T')
    hour(); minute(); second()
    chars("Z")
}

// Zone-local datetime yyyyMMdd'T'HHmmss, which only means anything alongside a TZID parameter.
private val LocalBasicDateTimeFormat = LocalDateTime.Format {
    year(); monthNumber(); day()
    char('T')
    hour(); minute(); second()
}

/** RFC 5545 UTC datetime (YYYYMMDDTHHMMSSZ) for the instant [millis]. */
fun icalUtcDateTime(millis: Long): String =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).format(UtcBasicDateTimeFormat)

/** RFC 5545 datetime for [millis] as wall time in [timeZone]; pair it with a TZID parameter. */
fun icalLocalDateTime(millis: Long, timeZone: TimeZone): String =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(timeZone).format(LocalBasicDateTimeFormat)

/**
 * RFC 5545 value for one occurrence of a timed event: this date at [timeOfDay] in [timeZone],
 * written as a UTC datetime so the value needs no TZID parameter. A date alone would be read back
 * as midnight, putting the occurrence at the wrong time of day.
 */
fun LocalDate.toIcalUtcDateTime(timeOfDay: LocalTime, timeZone: TimeZone): String =
    atTime(timeOfDay).toInstant(timeZone).toLocalDateTime(TimeZone.UTC).format(UtcBasicDateTimeFormat)

/** Length of the YYYYMMDD prefix parsed as a date (a trailing time is ignored). */
private const val BASIC_DATE_PREFIX_LENGTH = 8

/** Parses a basic iCal date (YYYYMMDD, optionally followed by a time) to a [LocalDate]. */
fun parseIcalBasicDate(value: String): LocalDate? =
    runCatching { AllDayFormat.parse(value.take(BASIC_DATE_PREFIX_LENGTH)) }.getOrNull()

/** Parses an RFC 5545 UNTIL value (date or datetime) to a [LocalDate] in [timeZone]. */
fun parseIcalUntil(value: String, timeZone: TimeZone): LocalDate? {
    if ('T' !in value) {
        return runCatching { AllDayFormat.parse(value) }.getOrNull()
    }
    return runCatching {
        BasicIsoInstantFormat.parse(value).toInstantUsingOffset().toLocalDateTime(timeZone).date
    }.getOrNull()
        // A floating UNTIL (no 'Z', no offset) is valid RFC 5545 alongside a
        // floating DTSTART, which ICS exporters do emit. It carries no instant
        // to convert, so the written calendar day is the only meaning it has;
        // refusing it here made RRule.parse drop the whole recurrence and the
        // event silently became one-off on import/read.
        ?: parseIcalBasicDate(value)
}

/**
 * The calendar day one EXDATE/RDATE value falls on, resolved in [timeZone].
 *
 * A date-only value already is that day. A datetime is an instant, so it has to be converted before
 * the day is taken: 22:00 in New York is written as the following day in UTC, and reading the day
 * straight off the string would move the occurrence. Falls back to the leading date for a datetime
 * that carries no offset, which is all a floating value can mean without its TZID.
 */
fun parseIcalOccurrenceDate(value: String, timeZone: TimeZone): LocalDate? =
    parseIcalUntil(value, timeZone) ?: parseIcalBasicDate(value)

/** Resolves [zoneId] safely, falling back to the system default zone when blank or unrecognized. */
fun safeTimeZone(zoneId: String?): TimeZone =
    zoneId?.takeIf { it.isNotBlank() }?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        ?: TimeZone.currentSystemDefault()

private const val MILLIS_PER_SECOND = 1_000L
private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_HOUR = 3_600_000L
private const val MILLIS_PER_DAY = 86_400_000L
private const val MILLIS_PER_WEEK = 7 * MILLIS_PER_DAY

private val ICAL_DURATION_REGEX = Regex(
    """^([+-])?P(?:(\d+)W|(\d+)S|(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?)$""",
    RegexOption.IGNORE_CASE,
)

/**
 * Parses an RFC 5545 duration (including weeks like `P1W`/`-P2W` and Android CalendarProvider's
 * compact `P3600S` form) into signed milliseconds, or null when malformed.
 */
fun parseIcalDurationMillis(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val match = ICAL_DURATION_REGEX.matchEntire(trimmed)
    if (match != null) {
        val sign = if (match.groupValues[1] == "-") -1L else 1L
        val weeks = match.groupValues[2].toLongOrNull()
        val bareSecs = match.groupValues[3].toLongOrNull()
        val days = match.groupValues[4].toLongOrNull()
        val hours = match.groupValues[5].toLongOrNull()
        val minutes = match.groupValues[6].toLongOrNull()
        val seconds = match.groupValues[7].toLongOrNull()
        if (weeks == null && bareSecs == null && days == null &&
            hours == null && minutes == null && seconds == null
        ) {
            return null
        }
        val total = (weeks ?: 0L) * MILLIS_PER_WEEK +
            (bareSecs ?: 0L) * MILLIS_PER_SECOND +
            (days ?: 0L) * MILLIS_PER_DAY +
            (hours ?: 0L) * MILLIS_PER_HOUR +
            (minutes ?: 0L) * MILLIS_PER_MINUTE +
            (seconds ?: 0L) * MILLIS_PER_SECOND
        return sign * total
    }
    val upper = trimmed.uppercase()
    if (!upper.startsWith("P") && !upper.startsWith("-P") && !upper.startsWith("+P")) return null
    return runCatching { Duration.parse(trimmed).inWholeMilliseconds }.getOrNull()
}

/**
 * Parses a CalendarProvider `EXDATE` or `RDATE` column value into occurrence dates in [eventZone].
 * Handles multi-line entries (`\n`-separated), `TZID=...:` / `VALUE=DATE:` parameter prefixes, and
 * Android `RecurrenceSet`'s `<tzid>;dt1,dt2` prefix form.
 */
fun parseProviderRecurrenceDates(raw: String?, eventZone: TimeZone): List<LocalDate> {
    if (raw.isNullOrBlank()) return emptyList()
    val result = mutableListOf<LocalDate>()
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        val (lineZone, valuesPart) = splitProviderDatePrefix(trimmed, eventZone)
        for (token in valuesPart.split(",")) {
            val value = token.trim().substringBefore('/')
            if (value.isEmpty()) continue
            val parsed = parseOccurrenceWithZone(value, lineZone, eventZone)
            if (parsed != null) result.add(parsed)
        }
    }
    return result
}

private fun splitProviderDatePrefix(line: String, fallbackZone: TimeZone): Pair<TimeZone, String> {
    // Form 1: "TZID=America/New_York:20260501T090000,..." or "VALUE=DATE:20260501,..."
    val colon = line.lastIndexOf(':')
    if (colon >= 0) {
        val prefix = line.substring(0, colon)
        val tzid = prefix.split(';')
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0].trim().equals("TZID", ignoreCase = true) }
            ?.get(1)?.trim()?.removeSurrounding("\"")
        val zone = tzid?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: fallbackZone
        return zone to line.substring(colon + 1)
    }
    // Form 2: Android CalendarProvider RecurrenceSet "America/New_York;20260501T090000,..."
    val semi = line.indexOf(';')
    if (semi >= 0) {
        val candidateZone = line.substring(0, semi).trim().removeSurrounding("\"")
        val zone = runCatching { TimeZone.of(candidateZone) }.getOrNull() ?: fallbackZone
        return zone to line.substring(semi + 1)
    }
    return fallbackZone to line
}

private fun parseOccurrenceWithZone(
    value: String,
    lineZone: TimeZone,
    eventZone: TimeZone,
): LocalDate? {
    if ('T' !in value) return parseIcalBasicDate(value)
    // Instant with Z or explicit offset resolves straight into eventZone.
    val instantDate = runCatching {
        BasicIsoInstantFormat.parse(value).toInstantUsingOffset().toLocalDateTime(eventZone).date
    }.getOrNull()
    if (instantDate != null) return instantDate
    // Floating datetime with a line-level TZID converts from lineZone into eventZone.
    val localDate = runCatching {
        LocalBasicDateTimeFormat.parse(value).toInstant(lineZone).toLocalDateTime(eventZone).date
    }.getOrNull()
    return localDate ?: parseIcalBasicDate(value)
}

/**
 * Computes the shifted end date/time when the start changes. All-day events preserve their calendar
 * day span directly so moving across a 23h/25h DST boundary never drops or adds a day.
 */
fun shiftEndPreservingDuration(
    allDay: Boolean,
    oldStartDate: LocalDate,
    oldStartTime: LocalTime,
    oldEndDate: LocalDate,
    oldEndTime: LocalTime,
    newStartDate: LocalDate,
    newStartTime: LocalTime,
    timezone: String,
): Pair<LocalDate, LocalTime> {
    if (allDay) {
        val spanDays = (oldEndDate.toEpochDays() - oldStartDate.toEpochDays()).toInt().coerceAtLeast(0)
        return newStartDate.plus(DatePeriod(days = spanDays)) to oldEndTime
    }
    val tz = safeTimeZone(timezone)
    val oldStart = oldStartDate.atTime(oldStartTime).toInstant(tz)
    val oldEnd = oldEndDate.atTime(oldEndTime).toInstant(tz)
    val dur = (oldEnd - oldStart).coerceAtLeast(Duration.ZERO)
    val newEndLdt = (newStartDate.atTime(newStartTime).toInstant(tz) + dur).toLocalDateTime(tz)
    return newEndLdt.date to newEndLdt.time
}

/** Resolves ACTION_INSERT begin/end millis into editor wall times (UTC + inclusive end for all-day). */
fun initialRouteDateTimes(
    beginTime: Long?,
    endTime: Long?,
    allDay: Boolean?,
    systemZone: TimeZone = TimeZone.currentSystemDefault(),
): Pair<LocalDateTime?, LocalDateTime?> {
    val zone = if (allDay == true) TimeZone.UTC else systemZone
    val beginLdt = beginTime?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(zone) }
    val rawEndLdt = endTime?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(zone) }
    val endLdt = when {
        rawEndLdt != null && allDay == true && beginLdt != null &&
            rawEndLdt.time == LocalTime(0, 0) && rawEndLdt.date > beginLdt.date ->
            LocalDateTime(rawEndLdt.date.minus(DatePeriod(days = 1)), LocalTime(0, 0))
        rawEndLdt != null -> rawEndLdt
        beginLdt != null && allDay != true ->
            (beginLdt.toInstant(zone) + 30.minutes).toLocalDateTime(zone)
        else -> beginLdt
    }
    return beginLdt to endLdt
}
