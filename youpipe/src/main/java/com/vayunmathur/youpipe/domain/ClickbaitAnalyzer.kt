package com.vayunmathur.youpipe.domain

/**
 * Clickbait scoring plus the transcript-derived honest-title fallback.
 * Scoring is the trained [TrainedModels] clickbait classifier (32k labeled
 * headlines); generation lives in [TitleGenerator]. The fallback never
 * invents text: it is the video's own first content chapter title or the
 * first spoken sentence of its content.
 */
object ClickbaitAnalyzer {

    const val MAX_HONEST_TITLE_CHARS = 80
    const val MIN_HONEST_TITLE_WORDS = 4

    /** Trained clickbait probability of a bare [title]. Feed-safe (no transcript needed). */
    fun scoreTitle(models: TrainedModels, title: String): Float = models.clickbaitProbability(title)

    fun isLikelyClickbait(models: TrainedModels, title: String): Boolean =
        scoreTitle(models, title) >= models.clickbaitThreshold()

    /**
     * The honest-title candidate for a video, or null when there is nothing
     * truthful to offer. Prefers the first content chapter title; otherwise
     * the first sentence spoken in the first content range.
     */
    fun honestTitle(
        models: TrainedModels,
        chapters: List<Pair<Int, String>>,
        cues: List<TranscriptCue>,
        segments: List<AiSegment>,
        durationMs: Long,
    ): String? {
        for ((timeMs, title) in chapters) {
            val cleaned = cleanCandidate(title) ?: continue
            if (segments.any { timeMs.toLong() in it.startMs until it.endMs }) continue
            if (models.clickbaitProbability(cleaned) >= models.clickbaitThreshold()) continue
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
        if (TrainedModels.tokenize(cleaned).size < MIN_HONEST_TITLE_WORDS) return null
        val capped = if (cleaned.length > MAX_HONEST_TITLE_CHARS) {
            cleaned.take(MAX_HONEST_TITLE_CHARS).substringBeforeLast(" ").trim()
        } else {
            cleaned
        }
        return capped.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() }
    }
}
