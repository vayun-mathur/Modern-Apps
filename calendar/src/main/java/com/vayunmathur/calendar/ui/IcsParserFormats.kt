package com.vayunmathur.calendar.ui

import com.vayunmathur.library.log.Log
import com.vayunmathur.calendar.domain.AllDayFormat
import com.vayunmathur.calendar.domain.BasicIsoInstantFormat
import com.vayunmathur.calendar.domain.parseIcalDurationMillis
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.format.char
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Instant

/** Reverses RFC 5545 TEXT escaping. */
internal fun unescapeIcsText(value: String): String {
    if ('\\' !in value) return value
    val out = StringBuilder(value.length)
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '\\' && i + 1 < value.length) {
            when (val next = value[i + 1]) {
                'n', 'N' -> out.append('\n')
                else -> out.append(next)
            }
            i += 2
        } else {
            out.append(c)
            i++
        }
    }
    return out.toString()
}

/** Finds the first ':' in [line] outside RFC 5545 double-quoted parameter values. */
internal fun indexOfUnquotedColon(line: String): Int {
    var inQuotes = false
    for (i in line.indices) {
        when (line[i]) {
            '"' -> inQuotes = !inQuotes
            ':' -> if (!inQuotes) return i
        }
    }
    return -1
}

/** Extracts the named RFC 5545 parameter from [left] (case-insensitive key, unquoted value). */
internal fun extractParam(left: String, name: String): String? {
    val parts = splitUnquotedSemicolons(left)
    for (i in 1 until parts.size) {
        val pair = parts[i].split('=', limit = 2)
        if (pair.size == 2 && pair[0].trim().equals(name, ignoreCase = true)) {
            return pair[1].trim().removeSurrounding("\"")
        }
    }
    return null
}

private fun splitUnquotedSemicolons(left: String): List<String> {
    val parts = mutableListOf<String>()
    var inQuotes = false
    var start = 0
    for (i in left.indices) {
        when (left[i]) {
            '"' -> inQuotes = !inQuotes
            ';' -> if (!inQuotes) {
                parts.add(left.substring(start, i))
                start = i + 1
            }
        }
    }
    parts.add(left.substring(start))
    return parts
}

/** The days a set of RDATE or EXDATE lines names, in [zone]. */
internal fun parseIcsDates(props: List<Pair<String, String>>, zone: TimeZone): List<LocalDate> =
    props.flatMap { (left, values) -> values.split(",").map { left to it.trim().substringBefore('/') } }
        .mapNotNull { (left, value) ->
            if (value.length == 8 && value.all { it.isDigit() }) {
                runCatching { AllDayFormat.parse(value) }.getOrNull()
            } else {
                parseICSTime(left, value).first?.let {
                    Instant.fromEpochMilliseconds(it).toLocalDateTime(zone).date
                }
            }
        }
        .distinct()
        .sorted()

// Parse ICS time value with optional params-left (like DTSTART;TZID=America/Los_Angeles)
internal fun parseICSTime(propLeft: String?, value: String?): Triple<Long?, Boolean, String?> {
    if (value == null) return Triple(null, false, null)

    val left = propLeft ?: ""
    val valueParam = extractParam(left, "VALUE")

    // Exact VALUE parameter check: substring contains("VALUE=DATE") misclassifies RFC 5545
    // VALUE=DATE-TIME as all-day and drops the property.
    val isAllDay = valueParam.equals("DATE", ignoreCase = true) ||
        (valueParam == null && value.length == 8 && value.all { it.isDigit() })

    return try {
        if (isAllDay) {
            val dt = AllDayFormat.parse(value)
            val start = dt.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
            Triple(start, true, "UTC")
        } else {
            if (value.endsWith("Z")) {
                val instant = runCatching { BasicIsoInstantFormat.parse(value).toInstantUsingOffset() }
                    .getOrElse { Instant.parse(value) }
                Triple(instant.toEpochMilliseconds(), false, "UTC")
            } else if (hasExplicitOffset(value)) {
                val instant = runCatching { BasicIsoInstantFormat.parse(value).toInstantUsingOffset() }
                    .getOrElse { Instant.parse(value) }
                Triple(instant.toEpochMilliseconds(), false, "UTC")
            } else {
                val tzid = extractTZID(left)
                val parsed = parseFloatingTime(value, tzid)
                if (parsed != null) {
                    val resolvedTz = tzid?.takeIf { runCatching { TimeZone.of(it) }.isSuccess }
                        ?: TimeZone.currentSystemDefault().id
                    Triple(parsed.toEpochMilliseconds(), false, resolvedTz)
                } else {
                    Triple(null, false, tzid)
                }
            }
        }
    } catch (expected: Exception) {
        Log.error("IcsImport", "Error parsing ICS time: $value", expected)
        Triple(null, false, null)
    }
}

internal fun extractTZID(left: String): String? = extractParam(left, "TZID")

/** Parses a floating (offset-less) ICS datetime in [tzid], trying each known format. */
private fun parseFloatingTime(value: String, tzid: String?): Instant? {
    val zone = tzid?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        ?: TimeZone.currentSystemDefault()
    val candidates = listOf(
        DateTimeFormat, DateTimeShortFormat, DashedDateTimeFormat, DashedDateTimeShortFormat,
    )
    for (fmt in candidates) {
        try {
            val ldt = LocalDateTime.parse(value, fmt)
            return ldt.toInstant(zone)
        } catch (_: IllegalArgumentException) {
            // try next candidate
        }
    }
    return null
}

internal fun tryParseDurationMillis(duration: String, startMillis: Long): Long? =
    parseIcalDurationMillis(duration)?.let { startMillis + it }

// Formats for local times without offset
val DateTimeFormat = LocalDateTime.Format {
    year(); monthNumber(); day()
    char('T')
    hour(); minute(); second()
}

val DateTimeShortFormat = LocalDateTime.Format {
    year(); monthNumber(); day()
    char('T')
    hour(); minute()
}

// Dashed ISO-8601 floating forms (e.g. 2025-01-01T09:00:00).
val DashedDateTimeFormat = LocalDateTime.Format {
    year(); char('-'); monthNumber(); char('-'); day()
    char('T')
    hour(); char(':'); minute(); char(':'); second()
}

val DashedDateTimeShortFormat = LocalDateTime.Format {
    year(); char('-'); monthNumber(); char('-'); day()
    char('T')
    hour(); char(':'); minute()
}

/** True when [value] carries an explicit numeric UTC offset (not a date dash). */
internal fun hasExplicitOffset(value: String): Boolean {
    if ('+' in value) return true
    val tIndex = value.indexOf('T')
    if (tIndex < 0) return false
    return '-' in value.substring(tIndex + 1)
}

/**
 * Parses a VALARM TRIGGER value to minutes-before-start, or null when it cannot be expressed
 * that way. Handles negative durations, zero (at-start = 0), and duration-with-absolute-time
 * forms (keeps only the duration half before ';'). Absolute datetimes and positive
 * (post-start) durations return null.
 */
internal fun parseTriggerMinutesBefore(raw: String): Int? {
    val durationPart = raw.substringBefore(';').trim()
    if (durationPart.isEmpty()) return null
    val s = durationPart.uppercase()
    if (!s.startsWith("P") && !s.startsWith("-P")) return null
    val millis = parseIcalDurationMillis(durationPart) ?: return null
    if (millis > 0L) return null
    val minutes = abs(millis) / 60_000L
    return if (minutes > Int.MAX_VALUE) Int.MAX_VALUE else minutes.toInt()
}
