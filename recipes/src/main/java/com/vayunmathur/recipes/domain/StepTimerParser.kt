package com.vayunmathur.recipes.domain

import kotlin.math.roundToLong

/** A countdown timer extracted from a recipe instruction step. */
data class ParsedStepTimer(
    val label: String,
    val durationSeconds: Long,
)

/**
 * Pure parser extracting actionable countdown durations from recipe instruction text
 * (e.g. `"bake for 25 minutes"`, `"simmer 1 hour 15 mins"`, `"rest 30 seconds"`,
 * `"sear 3-4 min"`).
 */
object StepTimerParser {
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3600L
    private const val MAX_TIMER_SECONDS = 24L * SECONDS_PER_HOUR

    private val COMPOUND_HOUR_MINUTE_REGEX =
        Regex(
            """(?i)\b(\d+(?:\.\d+)?)\s*(?:hours?|hrs?|h)\s*(?:and\s*)?(\d+(?:\.\d+)?)\s*(?:minutes?|mins?|m)\b""",
        )

    private val SINGLE_DURATION_REGEX =
        Regex(
            """(?i)\b(\d+(?:\.\d+)?)(?:\s*(?:[-–—]|to)\s*(\d+(?:\.\d+)?))?\s*""" +
                """(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b""",
        )

    /** Extracts distinct, bounded timers from [stepText] in order of appearance. */
    fun extractTimers(stepText: String): List<ParsedStepTimer> {
        if (stepText.isBlank()) return emptyList()
        val coveredRanges = mutableListOf<IntRange>()
        val compound = extractCompoundTimers(stepText, coveredRanges)
        val single = extractSingleTimers(stepText, coveredRanges)
        return (compound + single)
            .sortedBy { it.first }
            .map { it.second }
            .distinctBy { it.durationSeconds }
    }

    private fun extractCompoundTimers(
        stepText: String,
        coveredRanges: MutableList<IntRange>,
    ): List<Pair<Int, ParsedStepTimer>> =
        COMPOUND_HOUR_MINUTE_REGEX
            .findAll(stepText)
            .mapNotNull { match ->
                val hours = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                val mins = match.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
                val totalSeconds = (hours * SECONDS_PER_HOUR + mins * SECONDS_PER_MINUTE).roundToLong()
                if (totalSeconds !in 1L..MAX_TIMER_SECONDS) return@mapNotNull null
                coveredRanges += match.range
                match.range.first to ParsedStepTimer(formatDurationShort(totalSeconds), totalSeconds)
            }.toList()

    private fun extractSingleTimers(
        stepText: String,
        coveredRanges: List<IntRange>,
    ): List<Pair<Int, ParsedStepTimer>> =
        SINGLE_DURATION_REGEX
            .findAll(stepText)
            .mapNotNull { match ->
                val isCovered = coveredRanges.any { it.first <= match.range.first && match.range.last <= it.last }
                if (isCovered) return@mapNotNull null
                val first = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                val amount = match.groupValues[2].toDoubleOrNull() ?: first
                val multiplier = unitToSeconds(match.groupValues[3]) ?: return@mapNotNull null
                val totalSeconds = (amount * multiplier).roundToLong()
                if (totalSeconds !in 1L..MAX_TIMER_SECONDS) return@mapNotNull null
                match.range.first to ParsedStepTimer(formatDurationShort(totalSeconds), totalSeconds)
            }.toList()

    /** Formats [seconds] as a compact human label such as `"25m"`, `"1h 15m"`, or `"45s"`. */
    fun formatDurationShort(seconds: Long): String {
        val clamped = seconds.coerceAtLeast(0L)
        val hours = clamped / SECONDS_PER_HOUR
        val mins = (clamped % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val secs = clamped % SECONDS_PER_MINUTE
        return buildString {
            if (hours > 0L) append("${hours}h")
            if (mins > 0L) {
                if (isNotEmpty()) append(' ')
                append("${mins}m")
            }
            if (secs > 0L && hours == 0L) {
                if (isNotEmpty()) append(' ')
                append("${secs}s")
            }
            if (isEmpty()) append("0s")
        }
    }

    /** Formats [seconds] as a live digital clock (`HH:MM:SS` when >= 1h, else `MM:SS`). */
    fun formatClock(seconds: Long): String {
        val clamped = seconds.coerceAtLeast(0L)
        val hours = clamped / SECONDS_PER_HOUR
        val mins = (clamped % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val secs = clamped % SECONDS_PER_MINUTE
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, mins, secs)
        } else {
            "%02d:%02d".format(mins, secs)
        }
    }

    private fun unitToSeconds(unitRaw: String): Long? =
        when (unitRaw.lowercase()) {
            "h", "hr", "hrs", "hour", "hours" -> SECONDS_PER_HOUR
            "m", "min", "mins", "minute", "minutes" -> SECONDS_PER_MINUTE
            "s", "sec", "secs", "second", "seconds" -> 1L
            else -> null
        }
}
