package com.vayunmathur.youpipe.domain

import kotlin.math.exp

/**
 * Title-style clickbait scoring plus a transcript-derived honest-title
 * candidate. There is no text generation on device (no LLM by design), so
 * this never invents a title: the candidate is either the video's own first
 * content chapter title or the first spoken sentence of its content, and
 * when neither exists there is no replacement — only the score.
 */
object ClickbaitAnalyzer {

    /** Score at or above which a title is labeled clickbait. */
    const val LIKELY_THRESHOLD = 0.65f
    const val MAX_HONEST_TITLE_CHARS = 80
    const val MIN_HONEST_TITLE_WORDS = 4

    private val baitPhrases: List<Pair<String, Float>> = listOf(
        "you won't believe" to 2.6f, "you wont believe" to 2.6f,
        "won't believe what" to 2.6f, "gone wrong" to 2.2f,
        "gone sexual" to 2.2f, "what happens next" to 2.4f,
        "watch till the end" to 2.4f, "watch to the end" to 2.4f,
        "must watch" to 2.0f, "shocking" to 1.8f, "unbelievable" to 1.8f,
        "insane" to 1.4f, "crazy" to 1.0f, "mind blowing" to 1.8f,
        "mind-blowing" to 1.8f, "secret" to 1.2f, "exposed" to 1.8f,
        "destroyed" to 1.6f, "the truth about" to 1.8f, "truth about" to 1.6f,
        "they don't want you to know" to 2.6f, "dont want you to know" to 2.6f,
        "100%" to 1.6f, "100 percent" to 1.6f, "finally" to 0.8f,
        "i can't believe" to 2.0f, "i cant believe" to 2.0f,
        "biggest mistake" to 1.6f, "nobody talks about" to 2.0f,
        "no one talks about" to 2.0f, "game changer" to 1.2f,
        "life changing" to 1.4f, "you need to see" to 2.0f,
        "almost died" to 2.0f, "i quit" to 1.0f, "exposed" to 1.8f,
    )

    private val superlatives = setOf(
        "best", "worst", "biggest", "greatest", "ultimate", "perfect", "ever",
        "first", "only", "real", "true", "actual",
    )

    /** Clickbait probability of a bare [title], in [0, 1]. Pure; feed-safe (no transcript needed). */
    fun scoreTitle(title: String): Float {
        if (title.isBlank()) return 0f
        var score = -1.6f
        val lower = title.lowercase()
        for ((phrase, weight) in baitPhrases) {
            if (phrase in lower) score += weight
        }
        val letters = title.filter { it.isLetter() }
        if (letters.length >= 8) {
            val capsRatio = letters.count { it.isUpperCase() }.toFloat() / letters.length
            if (capsRatio > 0.6f) score += 1.6f else if (capsRatio > 0.35f) score += 0.8f
        }
        score += title.count { it == '!' } * 0.7f
        score += title.count { it == '?' } * 0.35f
        if ("..." in title || "…" in title) score += 0.8f
        if (title.count { !it.isLetterOrDigit() && !it.isWhitespace() } >= 4) score += 0.6f
        val tokens = TinyTextClassifier.tokenize(title)
        score += tokens.count { it in superlatives } * 0.45f
        if (Regex("""\b\d+\b""").containsMatchIn(title) && tokens.any { it in setOf("things", "ways", "reasons", "secrets", "facts") }) {
            score += 0.7f
        }
        // Emoji and symbol runs are thumbnail-bait rendered as text.
        score += title.count { it.code > 0x2000 } * 0.5f
        return (1.0 / (1.0 + exp(-score.toDouble()))).toFloat().coerceIn(0f, 1f)
    }

    fun isLikelyClickbait(title: String): Boolean = scoreTitle(title) >= LIKELY_THRESHOLD

    /**
     * The honest-title candidate for a video, or null when there is nothing
     * truthful to offer. Prefers the first content chapter title; otherwise
     * the first sentence spoken in the first content range.
     */
    fun honestTitle(
        chapters: List<Pair<Int, String>>,
        cues: List<TranscriptCue>,
        segments: List<AiSegment>,
        durationMs: Long,
    ): String? {
        for ((timeMs, title) in chapters) {
            val cleaned = cleanCandidate(title) ?: continue
            if (segments.any { timeMs.toLong() in it.startMs until it.endMs }) continue
            if (scoreTitle(cleaned) >= LIKELY_THRESHOLD) continue
            return cleaned
        }
        val firstContentStart = contentRanges(segments, durationMs).firstOrNull()?.first ?: 0L
        val sentence = cues
            .filter { it.startMs >= firstContentStart }
            .joinToString(" ") { it.text }
            .split(Regex("""(?<=[.!?])\s+"""))
            .firstOrNull()
            ?: return null
        return cleanCandidate(sentence)
    }

    /** Content (non-segment) ranges of a video, in order. */
    fun contentRanges(segments: List<AiSegment>, durationMs: Long): List<LongRange> {
        if (durationMs <= 0) return emptyList()
        val ranges = mutableListOf<LongRange>()
        var cursor = 0L
        for (segment in segments.sortedBy { it.startMs }) {
            if (segment.startMs > cursor) ranges += cursor until segment.startMs
            cursor = maxOf(cursor, segment.endMs)
        }
        if (cursor < durationMs) ranges += cursor until durationMs
        return ranges.filter { it.last - it.first > 0 }
    }

    private fun cleanCandidate(raw: String): String? {
        val cleaned = raw.replace(Regex("""\s+"""), " ").trim().trim('"')
        if (cleaned.isBlank()) return null
        if (TinyTextClassifier.tokenize(cleaned).size < MIN_HONEST_TITLE_WORDS) return null
        val capped = if (cleaned.length > MAX_HONEST_TITLE_CHARS) {
            cleaned.take(MAX_HONEST_TITLE_CHARS).substringBeforeLast(" ").trim()
        } else {
            cleaned
        }
        return capped.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() }
    }
}
