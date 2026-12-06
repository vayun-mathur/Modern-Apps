package com.vayunmathur.youpipe.domain

import kotlinx.serialization.Serializable

/** Immutable value describing transcript cue; carries startMs, endMs, text. */
@Serializable
data class TranscriptCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/**
 * Immutable value describing ai segment; carries category, startMs, endMs,
 * confidence. The on-device replacement for a SponsorBlock segment: same
 * playback contract (category + millisecond range), produced locally by
 * [SponsorSegmentDetector] instead of a community database.
 */
@Serializable
data class AiSegment(
    val category: String,
    val startMs: Long,
    val endMs: Long,
    val confidence: Float,
) {
    val start: Long get() = startMs
    val end: Long get() = endMs
}

/** Immutable value describing clickbait result; carries score, honestTitle. */
@Serializable
data class ClickbaitResult(
    val score: Float,
    val honestTitle: String? = null,
)

/** Immutable value describing representative frame; carries timestampMs, previewUrl. */
@Serializable
data class RepresentativeFrame(
    val timestampMs: Long,
    val previewUrl: String?,
)

/** SponsorBlock-compatible category ids, shared by detector, settings and player. */
object AiCategories {
    const val SPONSOR = "sponsor"
    const val SELFPROMO = "selfpromo"
    const val INTERACTION = "interaction"
    const val INTRO = "intro"
    const val OUTRO = "outro"
    const val PREVIEW = "preview"
    const val MUSIC_OFFTOPIC = "music_offtopic"
    const val FILLER = "filler"

    val ALL: List<String> = listOf(
        SPONSOR, SELFPROMO, INTERACTION, INTRO, OUTRO, PREVIEW, MUSIC_OFFTOPIC, FILLER,
    )

    /** Categories that carry no main content; the complement is skippable-free content. */
    val NON_CONTENT: Set<String> = setOf(SPONSOR, SELFPROMO, INTERACTION, INTRO, OUTRO, PREVIEW, FILLER)
}

/** What playback should do when the playhead enters a segment of a category. */
enum class SegmentAction { SKIP, NOTIFY, OFF }
