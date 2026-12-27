package com.vayunmathur.recipes.domain

import kotlin.math.roundToInt

/**
 * Pure ISO-8601 duration parser and serializer for Schema.org Recipe `prepTime`, `cookTime`,
 * and `totalTime` values (e.g. `PT25M`, `PT1H30M`, `P0DT0H45M`).
 */
object IsoDurationParser {
    private const val MINUTES_PER_HOUR = 60
    private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR
    private const val SECONDS_PER_MINUTE = 60.0

    private val ISO_DURATION_REGEX =
        Regex(
            """^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$""",
            RegexOption.IGNORE_CASE,
        )

    private val HUMAN_HOUR_REGEX = Regex("""(?i)(\d+(?:\.\d+)?)\s*(?:hours?|hrs?|h)\b""")
    private val HUMAN_MIN_REGEX = Regex("""(?i)(\d+(?:\.\d+)?)\s*(?:minutes?|mins?|m)\b""")

    /** Parses an ISO-8601 duration or human duration string into non-negative whole minutes. */
    fun parseToMinutes(raw: String?): Int {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return 0

        val iso = ISO_DURATION_REGEX.matchEntire(trimmed)
        if (iso != null && trimmed.length > 1) {
            val days = iso.groupValues[1].toIntOrNull() ?: 0
            val hours = iso.groupValues[2].toIntOrNull() ?: 0
            val mins = iso.groupValues[3].toIntOrNull() ?: 0
            val secs = iso.groupValues[4].toDoubleOrNull() ?: 0.0
            return (days * MINUTES_PER_DAY + hours * MINUTES_PER_HOUR + mins + (secs / SECONDS_PER_MINUTE).roundToInt())
                .coerceAtLeast(0)
        }

        val plainInt = trimmed.toIntOrNull()
        if (plainInt != null) return plainInt.coerceAtLeast(0)

        var total = 0
        HUMAN_HOUR_REGEX.find(trimmed)?.groupValues?.get(1)?.toDoubleOrNull()?.let {
            total += (it * MINUTES_PER_HOUR).roundToInt()
        }
        HUMAN_MIN_REGEX.find(trimmed)?.groupValues?.get(1)?.toDoubleOrNull()?.let {
            total += it.roundToInt()
        }
        return total.coerceAtLeast(0)
    }

    /** Formats a positive minute count as an ISO-8601 duration string (`PT25M`, `PT1H30M`), or null if <= 0. */
    fun formatFromMinutes(minutes: Int): String? {
        if (minutes <= 0) return null
        val hours = minutes / MINUTES_PER_HOUR
        val rem = minutes % MINUTES_PER_HOUR
        return buildString {
            append("PT")
            if (hours > 0) append("${hours}H")
            if (rem > 0) append("${rem}M")
        }
    }
}
