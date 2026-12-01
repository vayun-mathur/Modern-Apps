package com.vayunmathur.weather.domain

import com.vayunmathur.library.ui.DateString
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.library.util.localizedAmPmMarker
import kotlinx.datetime.format.DateTimeFormat
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.library.util.localizedMonthNames
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.format
import kotlinx.datetime.format.DayOfWeekNames
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Centralized date/time display formatting for the weather module, built on
 * kotlinx-datetime format builders instead of hand-rolled weekday/month/hour
 * arrays. Every helper preserves the exact strings the screens rendered before.
 */

/** "3 PM" / "12 AM" — 12-hour clock, no minutes. */
private val HourAmPm: DateTimeFormat<LocalTime> get() = LocalTime.Format {
    amPmHour(Padding.NONE)
    char(' ')
    localizedAmPmMarker()
}

/** "09:00" / "15:00" — 24-hour hour, padded, minutes pinned to :00 for hour axes. */
private val HourOfDayWithZero = LocalTime.Format {
    hour()
    char(':')
    char('0')
    char('0')
}

/** "9" / "15" — bare 24-hour hour, no padding. */
private val HourOfDayBare = LocalTime.Format {
    hour(Padding.NONE)
}

/** "Mon" … "Sun". */
private val WeekdayShort: DateTimeFormat<LocalDate> get() = LocalDate.Format {
    dayOfWeek(DayOfWeekNames(localizedDayOfWeekNames(DateNameStyle.SHORT)))
}

/** "Wed 25 Jun". */
private val DayMonthLabel: DateTimeFormat<LocalDate> get() = LocalDate.Format {
    dayOfWeek(DayOfWeekNames(localizedDayOfWeekNames(DateNameStyle.SHORT)))
    char(' ')
    day(Padding.NONE)
    char(' ')
    monthName(MonthNames(localizedMonthNames(DateNameStyle.SHORT)))
}

/**
 * Wall-clock time for [epochSec] in the forecast location's zone. Pass the
 * response's `utc_offset_seconds`; null keeps the device time zone (previews
 * and callers with no location context).
 */
private fun localTimeAt(epochSec: Long, utcOffsetSeconds: Int? = null): LocalTime {
    // A location's wall clock is the UTC instant shifted by its offset, read
    // back as UTC fields. (Instant.toLocalDateTime(UtcOffset) is internal in
    // this kotlinx-datetime version, so shift-then-read-in-UTC instead.)
    return if (utcOffsetSeconds != null) {
        Instant.fromEpochSeconds(epochSec + utcOffsetSeconds).toLocalDateTime(TimeZone.UTC).time
    } else {
        Instant.fromEpochSeconds(epochSec).toLocalDateTime(TimeZone.currentSystemDefault()).time
    }
}

/** Resolve an IANA time-zone id (the bundle's `tz`), null when unknown. */
fun resolveTimeZone(tzId: String?): TimeZone? =
    tzId?.takeIf { it.isNotBlank() }?.let { runCatching { TimeZone.of(it) }.getOrNull() }

/**
 * The forecast location's IANA zone, null when its `timezone` id is
 * unresolvable. A `timezone` of "UTC" with a non-zero `utcOffsetSeconds`
 * is the mapper's fixed-offset fallback shape (no real zone supplied),
 * so it resolves to null here too and callers keep the fixed offset.
 */
fun ForecastResponse.locationZone(): TimeZone? {
    if (timezone == "UTC" && utcOffsetSeconds != 0) return null
    return resolveTimeZone(timezone)
}

private fun localTimeAt(epochSec: Long, zone: TimeZone): LocalTime =
    Instant.fromEpochSeconds(epochSec).toLocalDateTime(zone).time

/** Hour-axis label "3 PM" / "09:00" for an epoch second in the location's zone. */
fun formatHourAxisLabel(epochSec: Long, use24Hour: Boolean, utcOffsetSeconds: Int? = null): String =
    DateString.hourLabel(localTimeAt(epochSec, utcOffsetSeconds), use24Hour)

/** Hour-axis label "3 PM" / "09:00" for an epoch second in [zone] (DST-aware). */
fun formatHourAxisLabel(epochSec: Long, use24Hour: Boolean, zone: TimeZone): String =
    DateString.hourLabel(localTimeAt(epochSec, zone), use24Hour)

/** Hourly-strip label "3 PM" / "9" for an epoch second in the location's zone. */
fun formatStripHour(epochSec: Long, use24Hour: Boolean, utcOffsetSeconds: Int? = null): String =
    localTimeAt(epochSec, utcOffsetSeconds).format(if (use24Hour) HourOfDayBare else HourAmPm)

/** Hourly-strip label "3 PM" / "9" for an epoch second in [zone] (DST-aware). */
fun formatStripHour(epochSec: Long, use24Hour: Boolean, zone: TimeZone): String =
    localTimeAt(epochSec, zone).format(if (use24Hour) HourOfDayBare else HourAmPm)

/** Clock time "3:05 PM" / "15:00" for an epoch second in the location's zone. */
fun formatClockTime(epochSec: Long, use24Hour: Boolean, utcOffsetSeconds: Int? = null): String =
    DateString.time(localTimeAt(epochSec, utcOffsetSeconds), use24Hour)

/** Clock time "3:05 PM" / "15:00" for an epoch second in [zone] (DST-aware). */
fun formatClockTime(epochSec: Long, use24Hour: Boolean, zone: TimeZone): String =
    DateString.time(localTimeAt(epochSec, zone), use24Hour)

/** "Wed 25 Jun" for an ISO date like 2026-06-25; echoes the input on parse failure. */
fun formatDayMonthLabel(isoDate: String): String {
    val date = runCatching { LocalDate.parse(isoDate) }.getOrNull() ?: return isoDate
    return date.format(DayMonthLabel)
}

/** "3 PM · Wed" (or "15:00 · Wed") for an ISO time like 2026-06-25T15:00. */
fun formatSelectedHourLabel(isoTime: String, use24Hour: Boolean): String {
    val ldt = runCatching { LocalDateTime.parse(isoTime) }.getOrNull() ?: return isoTime
    val hour = ldt.time.format(if (use24Hour) HourOfDayWithZero else HourAmPm)
    val weekday = ldt.date.format(WeekdayShort)
    return "$hour · $weekday"
}

/**
 * "3 PM · Wed" (or "15:00 · Wed") for a UTC instant ISO string (e.g.
 * `2026-07-01T18:00Z`, or an offset/naive-UTC variant), rendered in [zone].
 * Used by the map to localize model UTC steps to the viewer's — or the
 * zoomed-in region's — time zone. Echoes the input on parse failure.
 */
fun formatInstantInZone(utcIso: String, zone: TimeZone, use24Hour: Boolean): String {
    val epochSec = parseUtcIsoToEpochSec(utcIso) ?: return utcIso
    val ldt = Instant.fromEpochSeconds(epochSec).toLocalDateTime(zone)
    val hour = ldt.time.format(if (use24Hour) HourOfDayWithZero else HourAmPm)
    val weekday = ldt.date.format(WeekdayShort)
    return "$hour · $weekday"
}

/** Parse a UTC ISO string with a trailing `Z`, an explicit offset, or none (naive = UTC). */
fun parseUtcIsoToEpochSec(iso: String): Long? =
    runCatching { Instant.parse(iso).epochSeconds }.getOrNull()
        ?: runCatching { LocalDateTime.parse(iso.removeSuffix("Z")).toInstant(UtcOffset.ZERO).epochSeconds }.getOrNull()

/** Format [epochSec] as a UTC ISO string (`2026-07-15T20:00Z`), the shape of the map's `valid_times`. */
fun formatUtcIso(epochSec: Long): String {
    val ldt = Instant.fromEpochSeconds(epochSec).toLocalDateTime(TimeZone.UTC)
    val d = ldt.date
    val t = ldt.time
    return String.format(
        java.util.Locale.US, "%04d-%02d-%02dT%02d:%02dZ",
        d.year, d.monthNumber, d.dayOfMonth, t.hour, t.minute,
    )
}

/**
 * Convert a naive location-local ISO string (e.g. `2026-07-15T14:00`, as in
 * `hourly.time`) to the UTC ISO shape the map's `valid_times` use, via the
 * forecast's [utcOffsetSec]. Null when [iso] does not parse.
 */
fun localIsoToUtcIso(iso: String, utcOffsetSec: Int): String? =
    parseLocalIsoToEpochSec(iso, utcOffsetSec)?.let { formatUtcIso(it) }

/**
 * Convert a naive location-local ISO string to the UTC ISO shape the map's
 * `valid_times` use, via the location's IANA [zone] (DST-aware: the offset
 * is the one in force at that local time, not the fetch-time offset).
 * Null when [iso] does not parse.
 */
fun localIsoToUtcIso(iso: String, zone: TimeZone): String? =
    parseLocalIsoToEpochSec(iso, zone)?.let { formatUtcIso(it) }

/**
 * Recover a true epoch from a naive location-local ISO string using the
 * location's IANA [zone] — the offset is the one in force at that local
 * time, so strings on the far side of a DST transition round-trip exactly.
 * Null when [iso] does not parse.
 */
fun parseLocalIsoToEpochSec(iso: String, zone: TimeZone): Long? = runCatching {
    LocalDateTime.parse(iso).toInstant(zone).epochSeconds
}.getOrNull()

/**
 * The bundle mapper emits local-time ISO strings with no offset (e.g.
 * `2024-05-30T05:42`). Combine with `utc_offset_seconds` from the response to
 * recover a true epoch, falling back to explicit-offset / `Z` strings.
 */
fun parseLocalIsoToEpochSec(iso: String, utcOffsetSec: Int = 0): Long? = runCatching {
    LocalDateTime.parse(iso).toInstant(UtcOffset(seconds = utcOffsetSec)).epochSeconds
}.getOrNull()
    ?: runCatching { Instant.parse("$iso:00Z").epochSeconds }.getOrNull()
    ?: runCatching { Instant.parse(iso).epochSeconds }.getOrNull()
