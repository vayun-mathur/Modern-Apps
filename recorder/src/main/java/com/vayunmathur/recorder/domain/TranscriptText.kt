package com.vayunmathur.recorder.domain

/**
 * Collapses every whitespace run (spaces, tabs, newlines) to one space and trims the ends.
 * Part of the pure transcript assembly rules: no Android, no recognizer in this file.
 */
fun normaliseTranscriptText(text: String): String = text.trim().replace(Regex("\\s+"), " ")

/**
 * Joins recognizer segments into one transcript: blank segments are
 * dropped, each segment is normalised, and segments join with one space.
 */
fun joinTranscriptSegments(segments: List<String>): String =
    segments.map(::normaliseTranscriptText).filter { it.isNotEmpty() }.joinToString(" ")

/**
 * Appends one recognised [addition] to [existing] sensibly: a blank side
 * yields the other side, an addition already at the tail is not repeated,
 * and anything else joins with a single space.
 */
fun appendTranscript(
    existing: String,
    addition: String,
): String {
    val base = normaliseTranscriptText(existing)
    val extra = normaliseTranscriptText(addition)
    return when {
        extra.isEmpty() -> base
        base.isEmpty() -> extra
        base.endsWith(extra) -> base
        else -> "$base $extra"
    }
}

/** The stored form of a user-edited transcript: ends trimmed, interior left as written. */
fun cleanEditedTranscript(text: String): String = text.trim()
