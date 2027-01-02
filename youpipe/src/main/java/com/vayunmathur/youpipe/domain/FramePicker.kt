package com.vayunmathur.youpipe.domain

import kotlin.math.abs

/** Pure-Kotlin description of one YouTube storyboard sprite-sheet level (`i.ytimg.com/sb/...`). */
data class StoryboardFrameset(
    val urls: List<String>,
    val frameWidth: Int,
    val frameHeight: Int,
    val totalCount: Int,
    val durationPerFrameMs: Int,
    val framesPerPageX: Int,
    val framesPerPageY: Int,
)

/** One exact frame tile inside a YouTube storyboard sprite sheet. */
data class StoryboardFrameCrop(
    val sheetUrl: String,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val timestampMs: Long,
)

/** Resolved local frame choice for a watched video at a target timestamp. */
sealed interface WatchFrameChoice {
    /** Directly loadable single-frame URL (chapter preview or `i.ytimg.com/vi/<id>/hq{1,2,3}.jpg`). */
    data class DirectUrl(val url: String) : WatchFrameChoice

    /** Storyboard sprite-sheet tile to crop locally, with a direct YouTube frame fallback URL. */
    data class StoryboardTile(
        val crop: StoryboardFrameCrop,
        val fallbackUrl: String,
    ) : WatchFrameChoice
}

/**
 * Picks a real representative frame for a video without any vision model:
 * - For feed/list rows with a DeArrow timestamp, maps the timestamp to YouTube's built-in
 *   480x360 real video-frame endpoints (`hq1.jpg` ~25%, `hq2.jpg` ~50%, `hq3.jpg` ~75%).
 * - For watch pages with chapter previews or storyboard specs, picks the closest nearby
 *   chapter preview or exact storyboard sprite-sheet tile before falling back to `hq{1,2,3}.jpg`.
 * - For on-device AI analysis without DeArrow metadata, selects the chapter preview at the
 *   midpoint of the longest non-skippable content range.
 */
object FramePicker {

    private const val EARLY_FRAME_FRACTION = 0.375
    private const val LATE_FRAME_FRACTION = 0.625
    private const val MILLIS_PER_SECOND = 1_000.0
    internal const val DEFAULT_CHAPTER_NEAR_MS = 15_000L

    /**
     * Maps [timestampSeconds] onto YouTube's built-in 480x360 real video-frame endpoints
     * (`hq1.jpg` for `< 0.375 * duration`, `hq2.jpg` for `0.375..0.625` or unknown duration,
     * `hq3.jpg` for `> 0.625 * duration`).
     */
    fun youtubeFrameUrl(
        videoId: String,
        timestampSeconds: Double,
        durationSeconds: Double? = null,
    ): String {
        val frameIndex = when {
            durationSeconds == null || !durationSeconds.isFinite() || durationSeconds <= 0.0 -> 2
            timestampSeconds < EARLY_FRAME_FRACTION * durationSeconds -> 1
            timestampSeconds > LATE_FRAME_FRACTION * durationSeconds -> 3
            else -> 2
        }
        return "https://i.ytimg.com/vi/$videoId/hq$frameIndex.jpg"
    }

    /**
     * Returns the chapter preview URL closest to [targetTimestampMs] when one lies within
     * [maxDistanceMs], or null when no nearby chapter preview exists.
     */
    fun pickChapterPreviewNear(
        chapterPreviews: List<Pair<Int, String?>>,
        targetTimestampMs: Long,
        maxDistanceMs: Long = DEFAULT_CHAPTER_NEAR_MS,
    ): String? {
        val candidates = chapterPreviews.filter { !it.second.isNullOrBlank() }
        if (candidates.isEmpty() || maxDistanceMs < 0L) return null
        val nearest = candidates.minByOrNull { abs(it.first.toLong() - targetTimestampMs) } ?: return null
        return if (abs(nearest.first.toLong() - targetTimestampMs) <= maxDistanceMs) {
            nearest.second
        } else {
            null
        }
    }

    /**
     * Selects the highest-resolution valid storyboard level and computes the exact sprite-sheet
     * tile bounds for [targetTimestampMs], or null when no valid storyboard is available.
     */
    fun pickStoryboardCrop(
        storyboards: List<StoryboardFrameset>,
        targetTimestampMs: Long,
    ): StoryboardFrameCrop? {
        val best = storyboards
            .filter {
                it.urls.isNotEmpty() &&
                    it.frameWidth > 0 &&
                    it.frameHeight > 0 &&
                    it.totalCount > 0 &&
                    it.durationPerFrameMs > 0 &&
                    it.framesPerPageX > 0 &&
                    it.framesPerPageY > 0
            }
            .maxByOrNull { it.frameWidth.toLong() * it.frameHeight.toLong() }
            ?: return null
        val framesPerSheet = best.framesPerPageX * best.framesPerPageY
        val clampedMs = targetTimestampMs.coerceAtLeast(0L)
        val maxFrameIndex = minOf(best.totalCount - 1, best.urls.size * framesPerSheet - 1)
        if (maxFrameIndex < 0) return null
        val frameIndex = (clampedMs / best.durationPerFrameMs)
            .coerceIn(0L, maxFrameIndex.toLong())
            .toInt()
        val sheetIndex = frameIndex / framesPerSheet
        val relativeIndex = frameIndex % framesPerSheet
        val row = relativeIndex / best.framesPerPageX
        val col = relativeIndex % best.framesPerPageX
        return StoryboardFrameCrop(
            sheetUrl = best.urls[sheetIndex],
            left = col * best.frameWidth,
            top = row * best.frameHeight,
            width = best.frameWidth,
            height = best.frameHeight,
            timestampMs = clampedMs,
        )
    }

    /**
     * Resolves a watch-page frame for [targetTimestampMs]: prefers a nearby chapter preview,
     * otherwise a cropped YouTube storyboard sprite-sheet tile, falling back to `hq{1,2,3}.jpg`.
     */
    fun pickWatchFrame(
        videoId: String,
        targetTimestampMs: Long,
        durationSeconds: Double?,
        chapterPreviews: List<Pair<Int, String?>>,
        storyboards: List<StoryboardFrameset>,
    ): WatchFrameChoice {
        val fallbackUrl = youtubeFrameUrl(videoId, targetTimestampMs / MILLIS_PER_SECOND, durationSeconds)
        pickChapterPreviewNear(chapterPreviews, targetTimestampMs)?.let { chapterUrl ->
            return WatchFrameChoice.DirectUrl(chapterUrl)
        }
        pickStoryboardCrop(storyboards, targetTimestampMs)?.let { crop ->
            return WatchFrameChoice.StoryboardTile(crop, fallbackUrl)
        }
        return WatchFrameChoice.DirectUrl(fallbackUrl)
    }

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
