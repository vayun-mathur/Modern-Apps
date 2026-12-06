package com.vayunmathur.youpipe.domain

/**
 * Labels sponsor-like ranges in a timed transcript with [TinyTextClassifier].
 *
 * The transcript is grouped into windows of about [WINDOW_MS] (whole cues, so
 * boundaries always land on caption boundaries), each window is classified,
 * and windows whose best category clears its threshold are merged into
 * [AiSegment]s. Positional gates keep the classifier honest: an intro can
 * only open a video and an outro can only close one, wherever the words
 * appear. Segments shorter than [MIN_SEGMENT_MS] are dropped as noise.
 *
 * Pure and deterministic: same cues in, same segments out.
 */
object SponsorSegmentDetector {

    const val WINDOW_MS = 20_000L
    const val MIN_SEGMENT_MS = 4_000L
    const val MERGE_GAP_MS = 3_000L

    /** Minimum classifier probability for a window to take a category. */
    val THRESHOLDS: Map<String, Float> = mapOf(
        AiCategories.SPONSOR to 0.55f,
        AiCategories.SELFPROMO to 0.60f,
        AiCategories.INTERACTION to 0.60f,
        AiCategories.INTRO to 0.55f,
        AiCategories.OUTRO to 0.55f,
        AiCategories.PREVIEW to 0.65f,
        AiCategories.MUSIC_OFFTOPIC to 0.70f,
        AiCategories.FILLER to 0.75f,
    )

    /** Immutable value describing window; carries startMs, endMs, text. */
    internal data class Window(val startMs: Long, val endMs: Long, val text: String)

    internal fun windows(cues: List<TranscriptCue>): List<Window> {
        if (cues.isEmpty()) return emptyList()
        val result = mutableListOf<Window>()
        var windowStart = cues.first().startMs
        var windowEnd = cues.first().endMs
        val texts = mutableListOf<String>()
        fun flush() {
            if (texts.isNotEmpty()) {
                result += Window(windowStart, windowEnd, texts.joinToString(" "))
            }
        }
        for (cue in cues) {
            if (cue.startMs - windowStart >= WINDOW_MS && texts.isNotEmpty()) {
                flush()
                windowStart = cue.startMs
                texts.clear()
            }
            texts += cue.text
            windowEnd = maxOf(windowEnd, cue.endMs)
        }
        flush()
        return result
    }

    /** Low-information speech: few distinct words, heavy repetition. */
    internal fun fillerProbability(text: String): Float {
        val tokens = TinyTextClassifier.tokenize(text)
        if (tokens.size < 12) return 0f
        val uniqueRatio = tokens.toSet().size.toFloat() / tokens.size
        // Content speech sits near 0.6+ unique; filler loops drop far below.
        return ((0.45f - uniqueRatio) * 3f).coerceIn(0f, 1f)
    }

    fun detect(cues: List<TranscriptCue>, durationMs: Long): List<AiSegment> {
        if (cues.isEmpty() || durationMs <= 0) return emptyList()
        val labeled = mutableListOf<AiSegment>()
        for (window in windows(cues)) {
            val scores = TinyTextClassifier.classify(window.text).toMutableMap()
            // Filler has no lexicon; it is scored structurally instead.
            scores[AiCategories.FILLER] = fillerProbability(window.text)
            // Positional gates: intros open, outros close. The same words in
            // the middle of a video are content, not a segment.
            if (window.startMs > durationMs / 10 && window.startMs > 90_000) {
                scores.remove(AiCategories.INTRO)
            }
            if (window.endMs < durationMs - durationMs / 10 && window.endMs < durationMs - 90_000) {
                scores.remove(AiCategories.OUTRO)
            }
            val (category, probability) = scores.maxByOrNull { it.value } ?: continue
            val threshold = THRESHOLDS[category] ?: continue
            if (probability < threshold) continue
            labeled += AiSegment(category, window.startMs, window.endMs, probability)
        }
        return mergeAndSnap(labeled, cues)
    }

    /**
     * Merges adjacent same-category segments separated by less than
     * [MERGE_GAP_MS], snaps every boundary to the nearest cue edge, and drops
     * segments shorter than [MIN_SEGMENT_MS]. Confidence of a merged segment
     * is the duration-weighted mean of its parts.
     */
    internal fun mergeAndSnap(segments: List<AiSegment>, cues: List<TranscriptCue>): List<AiSegment> {
        if (segments.isEmpty()) return emptyList()
        val cueEdges: List<Long> = cues.flatMap { listOf(it.startMs, it.endMs) }.distinct().sorted()
        fun snap(timeMs: Long): Long {
            if (cueEdges.isEmpty()) return timeMs
            return cueEdges.minByOrNull { kotlin.math.abs(it - timeMs) } ?: timeMs
        }
        val sorted = segments.sortedBy { it.startMs }
        val merged = mutableListOf<AiSegment>()
        for (segment in sorted) {
            val last = merged.lastOrNull()
            if (last != null && last.category == segment.category &&
                segment.startMs - last.endMs in 0..MERGE_GAP_MS
            ) {
                val totalDuration = (last.endMs - last.startMs) + (segment.endMs - segment.startMs)
                val confidence = if (totalDuration > 0) {
                    (last.confidence * (last.endMs - last.startMs) +
                        segment.confidence * (segment.endMs - segment.startMs)) / totalDuration
                } else {
                    segment.confidence
                }
                merged[merged.lastIndex] = last.copy(endMs = segment.endMs, confidence = confidence)
            } else {
                merged += segment
            }
        }
        return merged
            .map { it.copy(startMs = snap(it.startMs), endMs = snap(it.endMs)) }
            .filter { it.endMs - it.startMs >= MIN_SEGMENT_MS }
            .sortedBy { it.startMs }
    }

    /** The playhead decision for [positionMs] under per-category [actions]. */
    fun actionAt(
        positionMs: Long,
        segments: List<AiSegment>,
        actions: Map<String, SegmentAction>,
    ): Pair<AiSegment, SegmentAction>? {
        val segment = segments.firstOrNull { positionMs in it.startMs until it.endMs } ?: return null
        val action = actions[segment.category] ?: SegmentAction.OFF
        return if (action == SegmentAction.OFF) null else segment to action
    }
}
