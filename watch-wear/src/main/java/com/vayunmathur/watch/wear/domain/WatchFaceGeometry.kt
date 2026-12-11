package com.vayunmathur.watch.wear.domain

import java.time.ZonedDateTime

/**
 * Pure clock geometry for the Watch app's own watch faces.
 *
 * Every face in this module is an original redraw written for this
 * repo: layout ideas (an analog dial, concentric progress rings, a
 * bold digital readout) are rendered from these angles with our own
 * Canvas code and system fonts. No Google watch-face assets, fonts,
 * previews or decompiled code are used anywhere in the faces.
 */
object WatchFaceGeometry {
    /** Degrees clockwise from 12 o'clock for the hour hand. */
    fun hourAngleDegrees(time: ZonedDateTime): Float {
        val hour12 = time.hour % 12
        return (hour12 + time.minute / 60f) * 30f
    }

    /** Degrees clockwise from 12 o'clock for the minute hand. */
    fun minuteAngleDegrees(time: ZonedDateTime): Float = (time.minute + time.second / 60f) * 6f

    /** Degrees clockwise from 12 o'clock for the second hand. */
    fun secondAngleDegrees(time: ZonedDateTime): Float = (time.second + time.nano / 1_000_000_000f) * 6f

    /** Fraction of the current hour elapsed, 0.0–1.0 (ring faces). */
    fun hourFraction(time: ZonedDateTime): Float = (time.minute * 60f + time.second) / 3600f

    /** Fraction of the current minute elapsed, 0.0–1.0 (ring faces). */
    fun minuteFraction(time: ZonedDateTime): Float = (time.second * 1_000_000_000L + time.nano) / 60_000_000_000f

    /** Fraction of the current 12-hour cycle elapsed, 0.0–1.0. */
    fun halfDayFraction(time: ZonedDateTime): Float {
        val seconds = (time.hour % 12) * 3600f + time.minute * 60f + time.second
        return seconds / (12f * 3600f)
    }

    /** "H:MM" in 12-hour form with no leading zero (e.g. "9:05"), or "HH:MM" in 24-hour form. */
    fun digitalTime(
        time: ZonedDateTime,
        is24Hour: Boolean = false,
    ): String {
        if (is24Hour) return "%02d:%02d".format(time.hour, time.minute)
        val hour12 =
            when (val h = time.hour % 12) {
                0 -> 12
                else -> h
            }
        return "%d:%02d".format(hour12, time.minute)
    }

    /** Fraction of the day elapsed, 0.0-1.0. */
    fun dayFraction(time: ZonedDateTime): Float = (time.hour * 3600f + time.minute * 60f + time.second) / 86400f

    /** "H:MM" padded hour, e.g. "09:05". */
    fun digitalTimePadded(time: ZonedDateTime): String {
        val hour12 =
            when (val h = time.hour % 12) {
                0 -> 12
                else -> h
            }
        return "%02d:%02d".format(hour12, time.minute)
    }

    /** Sweep in degrees for a 0.0-1.0 fraction of a full circle. */
    fun arcSweepDegrees(fraction: Float): Float = 360f * fraction.coerceIn(0f, 1f)

    /** Index of the current hour segment among [segments] equal segments of 12h. */
    fun hourSegment(
        time: ZonedDateTime,
        segments: Int,
    ): Int {
        if (segments <= 1) return 0
        return ((time.hour % 12) * segments / 12).coerceIn(0, segments - 1)
    }

    /** Word-clock phrase in words, e.g. "SIX THIRTY" (5-minute rounding omitted). */
    fun wordTime(time: ZonedDateTime): String {
        val hours =
            listOf("TWELVE", "ONE", "TWO", "THREE", "FOUR", "FIVE", "SIX", "SEVEN", "EIGHT", "NINE", "TEN", "ELEVEN")
        val hourWord = hours[time.hour % 12]
        return if (time.minute == 0) "$hourWord O'CLOCK" else "$hourWord ${"%02d".format(time.minute)}"
    }

    /** "MON 06" style short date line from the clock itself. */
    fun dateLine(time: ZonedDateTime): String = "%s %02d".format(time.dayOfWeek.name.take(3), time.dayOfMonth)

    /** Whole-second hand angle snapped down (ambient-friendly). */
    fun steppedSecondAngleDegrees(time: ZonedDateTime): Float = time.second * 6f
}
