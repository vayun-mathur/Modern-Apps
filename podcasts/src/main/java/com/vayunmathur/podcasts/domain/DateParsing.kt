package com.vayunmathur.podcasts.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Pure, non-throwing date parser supporting RFC 2822 / RFC 1123 RSS pubDate values,
 * ISO-8601 Atom timestamps, and numeric epoch seconds/millis.
 */
object DateParsing {
    private val rfcFormatters: List<DateTimeFormatter> =
        listOf(
            DateTimeFormatter.RFC_1123_DATE_TIME,
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("EEE, d MMM yyyy HH:mm:ss Z")
                .toFormatter(Locale.US),
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("EEE, d MMM yyyy HH:mm Z")
                .toFormatter(Locale.US),
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("d MMM yyyy HH:mm:ss Z")
                .toFormatter(Locale.US),
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("EEE, d MMM yyyy HH:mm:ss z")
                .toFormatter(Locale.US),
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("yyyy-MM-dd HH:mm:ss")
                .toFormatter(Locale.US)
                .withZone(ZoneOffset.UTC),
        )

    /** Parses [raw] into epoch milliseconds, or returns null when absent/unrecognized. */
    fun parseMillis(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toLongOrNull()?.let { num ->
            return if (num in 1L until EPOCH_SECONDS_CUTOFF) num * MILLIS_PER_SECOND else num
        }
        parseIsoInstant(text)?.let { return it }
        parseRfcDate(text)?.let { return it }
        return parseLocalDate(text)
    }

    private fun parseIsoInstant(text: String): Long? =
        try {
            Instant.parse(text).toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                ZonedDateTime.parse(text, DateTimeFormatter.ISO_DATE_TIME).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }

    private fun parseRfcDate(text: String): Long? {
        val normalized = normalizeTimezoneAbbrev(text)
        for (formatter in rfcFormatters) {
            try {
                return ZonedDateTime.parse(normalized, formatter).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                continue
            }
        }
        return null
    }

    private fun parseLocalDate(text: String): Long? =
        try {
            LocalDate
                .parse(text.take(ISO_DATE_LEN))
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }

    private fun normalizeTimezoneAbbrev(text: String): String {
        val collapsed = text.replace(MULTI_SPACE, " ")
        for ((abbr, offset) in TZ_OFFSETS) {
            if (collapsed.endsWith(" $abbr")) {
                return collapsed.dropLast(abbr.length) + offset
            }
        }
        return collapsed
    }

    private val MULTI_SPACE = Regex("""\s+""")
    private const val EPOCH_SECONDS_CUTOFF = 10_000_000_000L
    private const val MILLIS_PER_SECOND = 1_000L
    private const val ISO_DATE_LEN = 10

    private val TZ_OFFSETS =
        listOf(
            "UTC" to "+0000",
            "GMT" to "+0000",
            "EST" to "-0500",
            "EDT" to "-0400",
            "CST" to "-0600",
            "CDT" to "-0500",
            "MST" to "-0700",
            "MDT" to "-0600",
            "PST" to "-0800",
            "PDT" to "-0700",
        )
}
