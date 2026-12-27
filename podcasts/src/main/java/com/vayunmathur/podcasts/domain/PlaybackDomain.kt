package com.vayunmathur.podcasts.domain

import java.security.MessageDigest
import java.util.Locale

/**
 * Pure playback rules: speed clamping/formatting, sleep timer ticks, resume position
 * & completion detection, chapter lookup, queue ordering, URL validation, and show-notes cleanup.
 */
object PlaybackDomain {
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 3.0f
    const val DEFAULT_SPEED = 1.0f
    const val DEFAULT_SKIP_BACK_SEC = 15
    const val DEFAULT_SKIP_FORWARD_SEC = 30
    const val COMPLETION_FRACTION = 0.95
    const val COMPLETION_TAIL_MS = 15_000L
    const val MIN_RESUME_SAVE_MS = 3_000L
    const val SMART_REWIND_MS = 2_000L

    /** Standard speed presets presented in the speed picker. */
    val SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)

    /** Standard minute options presented in the sleep timer picker. */
    val SLEEP_TIMER_MINUTES: List<Int> = listOf(5, 15, 30, 45, 60)

    /** Supported local audiobook file extensions (lowercase, without leading dot). */
    val AUDIOBOOK_EXTENSIONS: Set<String> = setOf("m4b", "mp3", "ogg", "opus", "flac", "m4a")

    /** Clamps [speed] to `[0.5, 3.0]` rounded to two decimal places. */
    fun clampSpeed(speed: Float): Float {
        if (!speed.isFinite()) return DEFAULT_SPEED
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        return kotlin.math.round(clamped * 100f) / 100f
    }

    /** Formats a playback speed like `"1×"`, `"1.25×"`, or `"1.5×"`. */
    fun formatSpeed(speed: Float): String {
        val clamped = clampSpeed(speed)
        val formatted = String.format(Locale.US, "%.2f", clamped).trimEnd('0').trimEnd('.')
        return "$formatted×"
    }

    /** Formats a duration in milliseconds as `M:SS` or `H:MM:SS`. */
    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L) / 1_000L)
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /** Formats a byte count cleanly (`1.2 MB`, `420 KB`, `1.4 GB`). */
    fun formatFileSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", safe / 1_073_741_824.0)
            safe >= 1_048_576L -> String.format(Locale.US, "%.1f MB", safe / 1_048_576.0)
            safe >= 1_024L -> String.format(Locale.US, "%d KB", safe / 1_024L)
            else -> "$safe B"
        }
    }

    /** Builds a fresh [SleepTimerState] for [mode]. */
    fun startSleepTimer(mode: SleepTimerMode): SleepTimerState =
        when (mode) {
            SleepTimerMode.Off -> SleepTimerState(SleepTimerMode.Off, 0L)
            SleepTimerMode.EndOfEpisode -> SleepTimerState(SleepTimerMode.EndOfEpisode, 0L)
            is SleepTimerMode.Minutes -> {
                val mins = mode.minutes.coerceAtLeast(1)
                SleepTimerState(SleepTimerMode.Minutes(mins), mins * 60_000L)
            }
        }

    /**
     * Advances a timed sleep timer by [elapsedMs].
     * Returns the updated state and whether playback should pause now.
     */
    fun tickSleepTimer(
        state: SleepTimerState,
        elapsedMs: Long,
    ): Pair<SleepTimerState, Boolean> {
        if (state.mode !is SleepTimerMode.Minutes) return state to false
        val remaining = (state.remainingMs - elapsedMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        return if (remaining == 0L) {
            SleepTimerState(SleepTimerMode.Off, 0L) to true
        } else {
            state.copy(remainingMs = remaining) to false
        }
    }

    /** Returns true when [positionMs] has effectively finished an item of [durationMs]. */
    fun isCompleted(
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        if (durationMs <= 0L) return false
        val pos = positionMs.coerceAtLeast(0L)
        val remaining = durationMs - pos
        return remaining <= COMPLETION_TAIL_MS || pos.toDouble() / durationMs.toDouble() >= COMPLETION_FRACTION
    }

    /**
     * Computes the persisted resume position for [positionMs] in an item of [durationMs]:
     * completed items reset to 0, very short starts below [MIN_RESUME_SAVE_MS] store 0,
     * otherwise clamps into `[0, durationMs]`.
     */
    fun normalizeResumePosition(
        positionMs: Long,
        durationMs: Long,
    ): Long {
        if (positionMs < MIN_RESUME_SAVE_MS) return 0L
        if (durationMs > 0L && isCompleted(positionMs, durationMs)) return 0L
        return if (durationMs > 0L) positionMs.coerceIn(0L, durationMs) else positionMs.coerceAtLeast(0L)
    }

    /** Applies a small rewind on resume so listeners don't miss the start of a sentence. */
    fun computeResumeStart(
        savedPositionMs: Long,
        durationMs: Long,
    ): Long {
        val safe = savedPositionMs.coerceAtLeast(0L)
        if (safe <= SMART_REWIND_MS) return 0L
        val rewound = safe - SMART_REWIND_MS
        return if (durationMs > 0L) rewound.coerceAtMost(durationMs) else rewound
    }

    /** Finds the chapter active at [positionMs], or null when [chapters] is empty. */
    fun chapterAt(
        chapters: List<ChapterMark>,
        positionMs: Long,
    ): ChapterMark? {
        if (chapters.isEmpty()) return null
        val sorted = chapters.sortedBy { it.startMs }
        var active: ChapterMark? = null
        for (chapter in sorted) {
            if (chapter.startMs <= positionMs) active = chapter else break
        }
        return active ?: sorted.first()
    }

    /** Adds [itemId] to the tail of [queue] if absent; returns updated ordered IDs. */
    fun enqueueTail(
        queue: List<String>,
        itemId: String,
    ): List<String> = if (itemId in queue) queue else queue + itemId

    /** Places [itemId] at the front of [queue] (moving it if already queued). */
    fun enqueueNext(
        queue: List<String>,
        itemId: String,
    ): List<String> = listOf(itemId) + queue.filterNot { it == itemId }

    /** Reorders an item in [queue] from [fromIndex] to [toIndex]. */
    fun moveQueueItem(
        queue: List<String>,
        fromIndex: Int,
        toIndex: Int,
    ): List<String> {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return queue
        val mutable = queue.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }

    /** Returns true if [url] is a syntactically safe HTTP(S) URL without control chars. */
    fun isHttpUrl(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() || it.isWhitespace() }) return false
        val lower = trimmed.lowercase(Locale.US)
        val rest =
            when {
                lower.startsWith("https://") -> trimmed.substring(8)
                lower.startsWith("http://") -> trimmed.substring(7)
                else -> return false
            }
        val host = rest.substringBefore('/').substringBefore('?').substringBefore(':')
        return host.isNotEmpty() && host.contains('.')
    }

    /** Returns true if [fileName] has a supported audiobook extension. */
    fun isSupportedAudiobookFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in AUDIOBOOK_EXTENSIONS
    }

    /** Deterministic 16-hex-char SHA-256 prefix for stable IDs across runs. */
    fun stableId(
        prefix: String,
        seed: String,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { String.format(Locale.US, "%02x", it) }
        return "$prefix:$hex"
    }

    /** Strips HTML tags from podcast show notes while preserving readable paragraphs and bullets. */
    fun stripShowNotesHtml(raw: String): String {
        if (raw.isBlank()) return ""
        val withBreaks =
            raw
                .replace(BR_REGEX, "\n")
                .replace(BLOCK_CLOSE_REGEX, "\n\n")
                .replace(LI_OPEN_REGEX, "\n• ")
                .replace(TAG_REGEX, "")
        val decoded = decodeXmlEntities(withBreaks)
        return decoded
            .replace(CR_REGEX, "\n")
            .replace(TRIPLE_NEWLINE_REGEX, "\n\n")
            .trim()
    }

    /** Decodes standard XML/HTML character references safely without throwing. */
    fun decodeXmlEntities(text: String): String {
        if (!text.contains('&')) return text
        return ENTITY_REGEX.replace(text) { match ->
            val token = match.groupValues[1]
            NAMED_ENTITIES[token] ?: decodeNumericEntity(token) ?: match.value
        }
    }

    private fun decodeNumericEntity(token: String): String? {
        if (!token.startsWith("#")) return null
        val cp =
            if (token.startsWith("#x", ignoreCase = true)) {
                token.substring(2).toIntOrNull(16)
            } else {
                token.substring(1).toIntOrNull(10)
            }
        return cp?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) }
    }

    private val NAMED_ENTITIES =
        mapOf(
            "amp" to "&",
            "lt" to "<",
            "gt" to ">",
            "quot" to "\"",
            "apos" to "'",
            "nbsp" to " ",
            "ndash" to "–",
            "mdash" to "—",
        )

    private val BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val BLOCK_CLOSE_REGEX = Regex("""</(p|div|h[1-6]|blockquote)>""", RegexOption.IGNORE_CASE)
    private val LI_OPEN_REGEX = Regex("""<li[^>]*>""", RegexOption.IGNORE_CASE)
    private val TAG_REGEX = Regex("""<[^>]+>""")
    private val CR_REGEX = Regex("""\r\n?""")
    private val TRIPLE_NEWLINE_REGEX = Regex("""\n{3,}""")
    private val ENTITY_REGEX = Regex("""&([#a-zA-Z0-9]+);""")
}
