package com.vayunmathur.youpipe.domain

/**
 * Labels sponsor-like ranges in a timed transcript with the [TrainedModels]
 * segment classifiers.
 *
 * The transcript is grouped into windows of about [WINDOW_MS] (whole cues, so
 * boundaries always land on caption boundaries) and every window is scored
 * independently per category. The window scores are then decoded as a
 * sequence: a short smoothing pass, hysteresis (a segment opens only at the
 * category threshold but may extend while scores stay above 60% of it),
 * a per-category minimum duration, merging across short gaps, and snapping
 * to cue edges. Sequence decoding is what separates a sustained sponsor read
 * from a single content window that happens to mention a brand. Positional
 * gates keep the classifier honest: an intro can only open a video and an
 * outro can only close one, wherever the words appear. Sponsor windows are
 * also suppressed where the selfpromo model scores the same window higher
 * (competition): first-party promotion is the top sponsor false positive,
 * and the trainer's final_eval.py mirrors this rule.
 *
 * Pure and deterministic: same cues and weights in, same segments out.
 */
object SponsorSegmentDetector {
    const val WINDOW_MS = 10_000L
    const val MIN_SEGMENT_MS = 8_000L
    const val LONG_SEGMENT_MS = 12_000L
    const val MERGE_GAP_MS = 15_000L
    const val HYSTERESIS_RATIO = 0.6f

    /** Sponsor windows are suppressed where selfpromo scores above this ratio of the sponsor score. */
    const val COMPETITION_RATIO = 0.8f

    /** Immutable value describing window; carries startMs, endMs, text. */
    internal data class Window(
        val startMs: Long,
        val endMs: Long,
        val text: String,
    )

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

    /**
     * Window-context feature tokens, mirroring the trainer exactly: position
     * decile, speech-rate bucket, upper-case ratio bucket, music-tag flag,
     * cue-gap bucket, repeated-phrase bucket and video-duration bucket.
     */
    internal fun contextFeatures(
        window: Window,
        windowCues: List<TranscriptCue>,
        previousEndMs: Long?,
        bigramWindowCounts: Map<String, Int>,
        durationMs: Long,
    ): List<String> {
        val tokens = TrainedModels.tokenize(window.text)
        val features = mutableListOf<String>()
        val centerMs = (window.startMs + window.endMs) / 2
        features += "x:pos${minOf(9, (10 * centerMs / maxOf(durationMs, 1L)).toInt())}"
        val spanSec = maxOf(window.endMs - window.startMs, 1L) / 1000.0
        val wordsPerSec = tokens.size / spanSec
        features += "x:wps" +
            when {
                wordsPerSec < 2.0 -> "0"
                wordsPerSec < 3.5 -> "1"
                wordsPerSec < 5.0 -> "2"
                wordsPerSec < 6.5 -> "3"
                else -> "4"
            }
        val letters = window.text.filter { it.isLetter() }
        val capsRatio =
            if (letters.isEmpty()) {
                0f
            } else {
                letters.count { it.isUpperCase() }.toFloat() / letters.length
            }
        features += "x:caps" +
            when {
                capsRatio < 0.05f -> "0"
                capsRatio < 0.2f -> "1"
                capsRatio < 0.5f -> "2"
                else -> "3"
            }
        if (windowCues.any { "[music]" in it.text.lowercase() || "♪" in it.text }) {
            features += "x:music"
        }
        val gapSec = if (previousEndMs == null) 0.0 else (window.startMs - previousEndMs) / 1000.0
        features += "x:gap" +
            when {
                gapSec < 0.5 -> "0"
                gapSec < 1.5 -> "1"
                gapSec < 3.0 -> "2"
                else -> "3"
            }
        var repeated = 0
        var bigrams = 0
        for (i in 0 until tokens.size - 1) {
            bigrams++
            if ((bigramWindowCounts["${tokens[i]} ${tokens[i + 1]}"] ?: 0) > 1) repeated++
        }
        val repeatRatio = if (bigrams == 0) 0f else repeated.toFloat() / bigrams
        features += "x:rep" +
            when {
                repeatRatio < 0.1f -> "0"
                repeatRatio < 0.3f -> "1"
                else -> "2"
            }
        features += "x:dur" +
            when {
                durationMs < 300_000L -> "0"
                durationMs < 900_000L -> "1"
                durationMs < 1_800_000L -> "2"
                else -> "3"
            }
        return features
    }

    fun detect(
        models: TrainedModels,
        cues: List<TranscriptCue>,
        durationMs: Long,
    ): List<AiSegment> {
        if (cues.isEmpty() || durationMs <= 0) return emptyList()
        val wins = windows(cues)
        // Distinct-bigram window counts across the whole video (repeated phrases).
        val bigramWindowCounts = mutableMapOf<String, Int>()
        for (window in wins) {
            val tokens = TrainedModels.tokenize(window.text)
            val seen = HashSet<String>()
            for (i in 0 until tokens.size - 1) {
                seen += "${tokens[i]} ${tokens[i + 1]}"
            }
            for (bigram in seen) {
                bigramWindowCounts[bigram] = (bigramWindowCounts[bigram] ?: 0) + 1
            }
        }
        val scoresByCategory = mutableMapOf<String, FloatArray>()
        for (category in AiCategories.ALL) {
            val scores = FloatArray(wins.size)
            var previousEndMs: Long? = null
            for ((index, window) in wins.withIndex()) {
                val windowCues = cues.filter { it.endMs > window.startMs && it.startMs < window.endMs }
                val features =
                    models.textFeatures(window.text, models.usesV3Features(category)) +
                        if (models.usesV3Features(category)) {
                            contextFeatures(window, windowCues, previousEndMs, bigramWindowCounts, durationMs)
                        } else {
                            emptyList()
                        }
                var score = models.segmentProbability(category, features)
                // Positional gates: intros open, outros close. The same words
                // in the middle of a video are content, not a segment.
                if (category == AiCategories.INTRO &&
                    window.startMs > durationMs / 10 &&
                    window.startMs > 90_000
                ) {
                    score = 0f
                }
                if (category == AiCategories.OUTRO &&
                    window.endMs < durationMs - durationMs / 10 &&
                    window.endMs < durationMs - 90_000
                ) {
                    score = 0f
                }
                scores[index] = score
                previousEndMs = window.endMs
            }
            scoresByCategory[category] = scores
        }
        // Competition: a window the selfpromo model likes better than the
        // sponsor model is first-party promotion, not a sponsor read.
        val sponsorScores = scoresByCategory[AiCategories.SPONSOR]
        val selfpromoScores = scoresByCategory[AiCategories.SELFPROMO]
        if (sponsorScores != null && selfpromoScores != null) {
            for (i in sponsorScores.indices) {
                if (selfpromoScores[i] > sponsorScores[i] * COMPETITION_RATIO) {
                    sponsorScores[i] = 0f
                }
            }
        }
        val labeled = mutableListOf<AiSegment>()
        for (category in AiCategories.ALL) {
            val scores = scoresByCategory[category] ?: continue
            labeled += decode(category, scores, wins, models.segmentThreshold(category))
        }
        return mergeAndSnap(resolveOverlaps(labeled), cues)
    }

    /**
     * Hysteresis sequence decoding of one category's window scores: smooth,
     * open at [threshold], extend down to [HYSTERESIS_RATIO] of it, merge
     * across [MERGE_GAP_MS], drop below the category minimum duration.
     */
    internal fun decode(
        category: String,
        scores: FloatArray,
        wins: List<Window>,
        threshold: Float,
    ): List<AiSegment> {
        if (wins.isEmpty()) return emptyList()
        val smoothed = FloatArray(scores.size)
        for (i in scores.indices) {
            smoothed[i] =
                when {
                    scores.size < 3 || i == 0 || i == scores.lastIndex -> scores[i]
                    else -> 0.25f * scores[i - 1] + 0.5f * scores[i] + 0.25f * scores[i + 1]
                }
        }
        val low = threshold * HYSTERESIS_RATIO
        val raw = mutableListOf<AiSegment>()
        var i = 0
        while (i < smoothed.size) {
            if (smoothed[i] >= threshold) {
                var j = i
                while (j + 1 < smoothed.size && smoothed[j + 1] >= low) {
                    j++
                }
                var sum = 0f
                for (k in i..j) {
                    sum += smoothed[k]
                }
                raw += AiSegment(category, wins[i].startMs, wins[j].endMs, sum / (j - i + 1))
                i = j + 1
            } else {
                i++
            }
        }
        val minimum =
            if (category == AiCategories.SPONSOR || category == AiCategories.SELFPROMO) {
                LONG_SEGMENT_MS
            } else {
                MIN_SEGMENT_MS
            }
        return raw.filter { it.endMs - it.startMs >= minimum }
    }

    /** When two categories claim the same range, the higher-confidence one wins. */
    internal fun resolveOverlaps(segments: List<AiSegment>): List<AiSegment> {
        val kept = mutableListOf<AiSegment>()
        for (segment in segments.sortedByDescending { it.confidence }) {
            val overlaps =
                kept.any { other ->
                    val inter = minOf(segment.endMs, other.endMs) - maxOf(segment.startMs, other.startMs)
                    val union = maxOf(segment.endMs, other.endMs) - minOf(segment.startMs, other.startMs)
                    union > 0 && inter.toFloat() / union > 0.5f
                }
            if (!overlaps) kept += segment
        }
        return kept.sortedBy { it.startMs }
    }

    /**
     * Merges adjacent same-category segments separated by less than
     * [MERGE_GAP_MS], snaps every boundary to the nearest cue edge, and drops
     * segments below their category minimum. Confidence of a merged segment
     * is the duration-weighted mean of its parts.
     */
    internal fun mergeAndSnap(
        segments: List<AiSegment>,
        cues: List<TranscriptCue>,
    ): List<AiSegment> {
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
            if (last != null &&
                last.category == segment.category &&
                segment.startMs - last.endMs in 0..MERGE_GAP_MS
            ) {
                val totalDuration = (last.endMs - last.startMs) + (segment.endMs - segment.startMs)
                val confidence =
                    if (totalDuration > 0) {
                        (
                            last.confidence * (last.endMs - last.startMs) +
                                segment.confidence * (segment.endMs - segment.startMs)
                        ) / totalDuration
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
            .filter {
                val minimum =
                    if (it.category == AiCategories.SPONSOR || it.category == AiCategories.SELFPROMO) {
                        LONG_SEGMENT_MS
                    } else {
                        MIN_SEGMENT_MS
                    }
                it.endMs - it.startMs >= minimum
            }.sortedBy { it.startMs }
    }

    /** The playhead decision for [positionMs] under per-category [actions]. */
    fun actionAt(
        positionMs: Long,
        segments: List<AiSegment>,
        actions: Map<String, SegmentAction>,
    ): Pair<AiSegment, SegmentAction>? {
        val segment = segments.firstOrNull {
            positionMs in it.startMs until it.endMs &&
                (actions[it.category] ?: SegmentAction.OFF) != SegmentAction.OFF
        } ?: return null
        val action = actions[segment.category] ?: SegmentAction.OFF
        return segment to action
    }
}
