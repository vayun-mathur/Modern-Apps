package com.vayunmathur.youpipe.domain

/**
 * Picks a real representative frame for a video without any vision model:
 * the midpoint of the longest content range (everything the segment
 * detector did not label), rendered with the extractor's own per-chapter
 * preview images. A chapter preview is a frame the video itself carries,
 * so the replacement thumbnail can never show something the video does not
 * contain — the honest core of what DeArrow crowdsources.
 */
object FramePicker {

    /**
     * The representative frame, or null when no chapter preview exists to
     * show (the caller then keeps the original thumbnail rather than
     * inventing one).
     */
    fun pick(
        chapters: List<Pair<Int, String>>,
        chapterPreviews: List<Pair<Int, String?>>,
        segments: List<AiSegment>,
        durationMs: Long,
    ): RepresentativeFrame? {
        val previews = chapterPreviews.filter { !it.second.isNullOrBlank() }
        if (previews.isEmpty() || durationMs <= 0) return null
        val longestContent = ClickbaitAnalyzer.contentRanges(segments, durationMs)
            .maxByOrNull { it.last - it.first }
        val timestampMs = if (longestContent != null) {
            (longestContent.first + longestContent.last) / 2
        } else {
            durationMs / 2
        }
        // Latest preview at or before the timestamp; the first preview when
        // the timestamp precedes every chapter.
        val chosen = previews.lastOrNull { it.first.toLong() <= timestampMs }
            ?: previews.first()
        return RepresentativeFrame(timestampMs, chosen.second)
    }
}
