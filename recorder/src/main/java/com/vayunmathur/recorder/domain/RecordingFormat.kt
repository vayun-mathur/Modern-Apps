package com.vayunmathur.recorder.domain

/**
 * Pure formatting and titling rules for recordings: no Android, no clock.
 * Callers supply timestamps and labels so every result is deterministic.
 *
 * [MAX_TITLE_CHARS] is the longest title the UI and assistant contract accept.
 */
const val MAX_TITLE_CHARS = 120

/** Formats [durationMs] as `M:SS`, or `H:MM:SS` once it reaches an hour. Negative input reads as zero. */
fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L)
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(totalSeconds / 60, seconds)
    }
}

/**
 * Formats an active-recording timer as `MM:SS` (e.g. `00:14`), or `H:MM:SS`
 * once it reaches an hour. Negative input reads as zero.
 */
fun formatRecordingTimer(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L)
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

/** Formats a byte count with binary units, e.g. `512 B`, `1.5 KB`, `2.0 MB`. Negative input reads as zero. */
fun formatFileSize(sizeBytes: Long): String {
    val bytes = sizeBytes.coerceAtLeast(0L)
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        else -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

/**
 * Default title for a new recording: `Recording <dateLabel>`, where
 * [dateLabel] is a caller-formatted local timestamp. A blank label falls
 * back to the bare word so a title is never empty.
 */
fun defaultRecordingTitle(dateLabel: String): String {
    val label = dateLabel.trim()
    return if (label.isEmpty()) "Recording" else "Recording $label"
}

/**
 * Normalises a user-entered title: trims, collapses internal whitespace
 * runs to one space, and caps at [MAX_TITLE_CHARS]. Returns null when
 * nothing usable remains, so callers can reject the rename honestly.
 */
fun sanitiseTitle(raw: String): String? {
    val cleaned =
        raw
            .trim()
            .replace(Regex("\\s+"), " ")
            .take(MAX_TITLE_CHARS)
            .trim()
    return cleaned.ifEmpty { null }
}

/** Maximum length accepted for a single recording file name segment. */
private const val MAX_FILE_NAME_CHARS = 255

/** File name for the audio of a recording created at [createdAtMillis]: stable, sortable, `.m4a`. */
fun recordingFileName(createdAtMillis: Long): String = "recording-$createdAtMillis.m4a"

/**
 * Validates that [fileName] is a safe single path segment inside the
 * recordings directory (no separators, traversal segments, NUL bytes, or
 * surrounding whitespace).
 */
fun isSafeRecordingFileName(fileName: String): Boolean {
    if (fileName.isEmpty() || fileName.length > MAX_FILE_NAME_CHARS) return false
    if (fileName.trim() != fileName) return false
    if (fileName == "." || fileName == "..") return false
    if ('/' in fileName || '\\' in fileName || '\u0000' in fileName) return false
    if (".." in fileName) return false
    return true
}

/**
 * Returns the clamped playback fraction in `0f..1f` for [positionMs] out
 * of [durationMs], or `0f` when duration is not positive.
 */
fun formatPlaybackProgress(
    positionMs: Long,
    durationMs: Long,
): Float =
    if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
