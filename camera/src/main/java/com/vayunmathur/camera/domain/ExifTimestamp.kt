package com.vayunmathur.camera.domain

import kotlin.math.abs

/**
 * Pure EXIF timestamp and UTC-offset formatting helpers.
 *
 * EXIF 2.31 `OffsetTime` / `OffsetTimeOriginal` / `OffsetTimeDigitized` tags
 * use `±HH:MM` (e.g. `"-08:00"`, `"+05:30"`). Writing them beside
 * `DateTimeOriginal` stops Android's MediaScanner from inferring a bogus
 * timezone offset from a stale cached `GPSTimeStamp`, which otherwise shifts
 * MediaStore `DATE_TAKEN` hours into the past or future.
 */
object ExifTimestamp {

    private const val MS_PER_MINUTE = 60_000
    private const val MINUTES_PER_HOUR = 60
    private const val MAX_OFFSET_HOURS = 14

    /** Formats a timezone UTC offset in milliseconds as EXIF `±HH:MM`. */
    fun formatOffset(offsetMillis: Int): String {
        val totalMinutes = (offsetMillis / MS_PER_MINUTE)
            .coerceIn(-MAX_OFFSET_HOURS * MINUTES_PER_HOUR, MAX_OFFSET_HOURS * MINUTES_PER_HOUR)
        val sign = if (totalMinutes < 0) "-" else "+"
        val absMinutes = abs(totalMinutes)
        val hours = absMinutes / MINUTES_PER_HOUR
        val minutes = absMinutes % MINUTES_PER_HOUR
        return "$sign${twoDigits(hours)}:${twoDigits(minutes)}"
    }

    /** Formats wall-clock components as EXIF `yyyy:MM:dd HH:mm:ss`. */
    @Suppress("LongParameterList")
    fun formatDateTime(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): String =
        "${fourDigits(year)}:${twoDigits(month)}:${twoDigits(day)} " +
            "${twoDigits(hour)}:${twoDigits(minute)}:${twoDigits(second)}"

    private fun twoDigits(n: Int): String = n.coerceIn(0, 99).toString().padStart(2, '0')

    private fun fourDigits(n: Int): String = n.coerceIn(0, 9999).toString().padStart(4, '0')
}
