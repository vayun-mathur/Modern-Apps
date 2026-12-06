package com.vayunmathur.youpipe.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.youpipe.data.AiLabelCache
import com.vayunmathur.youpipe.domain.ClickbaitAnalyzer
import com.vayunmathur.youpipe.domain.FramePicker
import com.vayunmathur.youpipe.domain.SegmentAction
import com.vayunmathur.youpipe.domain.SponsorSegmentDetector
import com.vayunmathur.youpipe.domain.TranscriptCue
import com.vayunmathur.youpipe.network.TranscriptFetcher
import com.vayunmathur.youpipe.ui.SubtitleTrack
import com.vayunmathur.youpipe.ui.VideoChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * On-device AI analysis for one playing video: transcript → sponsor
 * segments, clickbait score, honest-title candidate and representative
 * frame. Everything runs locally (tiny hashed n-gram classifier in
 * `domain/`); the only network step is fetching the caption file the
 * extractor already resolved. Results are cached per hashed video id in
 * [AiLabelCache] and published into [YouPipeViewModel.VideoState].
 *
 * Fallback honesty: a video without captions gets chapter-title analysis
 * only (intro/outro/preview by chapter name, honest title from the first
 * content chapter) and [YouPipeViewModel.VideoState.hasTranscript] stays
 * false so the UI can say why no sponsor skips are available.
 */

internal val aiLabelCacheByVm = java.util.WeakHashMap<YouPipeViewModel, AiLabelCache>()

internal fun YouPipeViewModel.aiLabelCache(): AiLabelCache =
    aiLabelCacheByVm.getOrPut(this) { AiLabelCache(getApplication()) }

/** Launches (or reuses) the AI analysis for [videoID]; safe to call on every video load. */
fun YouPipeViewModel.launchAiAnalysis(
    videoID: Long,
    subtitles: List<SubtitleTrack>,
    chapters: List<VideoChapter>,
    durationSeconds: Long,
    title: String,
) {
    viewModelScope.launch(Dispatchers.Default) {
        val cached = aiLabelCache().read(videoID)
        if (cached != null) {
            videoStateMutable.update {
                it.copy(
                    sponsorSegments = cached.segments,
                    clickbait = cached.clickbait,
                    representativeFrame = cached.frame,
                    hasTranscript = cached.hasTranscript,
                    aiAnalyzed = true,
                )
            }
            return@launch
        }
        val durationMs = durationSeconds * 1000
        val cues = if (aiSponsorEnabledNow()) {
            TranscriptFetcher.fetchTranscript(subtitles)
        } else {
            null
        }
        val chapterPairs = chapters.map { it.time to it.title }
        val chapterPreviews = chapters.map { it.time to it.previewURL }
        val labels = if (cues != null) {
            val segments = SponsorSegmentDetector.detect(cues, durationMs)
            AiLabelCache.AiLabels(
                segments = segments,
                clickbait = com.vayunmathur.youpipe.domain.ClickbaitResult(
                    score = ClickbaitAnalyzer.scoreTitle(title),
                    honestTitle = ClickbaitAnalyzer.honestTitle(chapterPairs, cues, segments, durationMs),
                ),
                frame = FramePicker.pick(chapterPairs, chapterPreviews, segments, durationMs),
                hasTranscript = true,
            )
        } else {
            // No captions: chapters are the only timed text available. Their
            // titles still identify intros/outros/previews and still yield an
            // honest title and a real frame, but no sponsor reads are claimed.
            val pseudoCues = chapters.map {
                TranscriptCue(it.time.toLong(), it.time.toLong() + 5_000, it.title)
            }
            val segments = SponsorSegmentDetector.detect(pseudoCues, durationMs)
                .filter { it.category != com.vayunmathur.youpipe.domain.AiCategories.SPONSOR }
            AiLabelCache.AiLabels(
                segments = segments,
                clickbait = com.vayunmathur.youpipe.domain.ClickbaitResult(
                    score = ClickbaitAnalyzer.scoreTitle(title),
                    honestTitle = ClickbaitAnalyzer.honestTitle(chapterPairs, emptyList(), segments, durationMs),
                ),
                frame = FramePicker.pick(chapterPairs, chapterPreviews, segments, durationMs),
                hasTranscript = false,
            )
        }
        aiLabelCache().write(videoID, labels)
        videoStateMutable.update {
            it.copy(
                sponsorSegments = labels.segments,
                clickbait = labels.clickbait,
                representativeFrame = labels.frame,
                hasTranscript = labels.hasTranscript,
                aiAnalyzed = true,
            )
        }
    }
}

private suspend fun YouPipeViewModel.aiSponsorEnabledNow(): Boolean =
    DataStoreUtils.getInstance(getApplication()).getBooleanAwait("ai_sponsor_enabled", true)

/** Scores feed titles locally (no network, no transcript) for clickbait labels. */
fun YouPipeViewModel.scoreClickbaitForVideos(videos: List<com.vayunmathur.youpipe.ui.VideoInfo>) {
    if (!clickbaitEnabledNow()) return
    val fresh = videos.filter { it.videoID !in clickbaitCacheMutable.value }
    if (fresh.isEmpty()) return
    clickbaitCacheMutable.update { cache ->
        cache + fresh.associate { video ->
            video.videoID to com.vayunmathur.youpipe.domain.ClickbaitResult(
                score = ClickbaitAnalyzer.scoreTitle(video.name),
            )
        }
    }
}

internal fun YouPipeViewModel.clickbaitEnabledNow(): Boolean =
    DataStoreUtils.getInstance(getApplication()).getBoolean("ai_clickbait_enabled", true)

/** Default per-category playback actions for a fresh install. */
fun defaultSegmentActions(): Map<String, SegmentAction> = mapOf(
    com.vayunmathur.youpipe.domain.AiCategories.SPONSOR to SegmentAction.SKIP,
    com.vayunmathur.youpipe.domain.AiCategories.SELFPROMO to SegmentAction.SKIP,
    com.vayunmathur.youpipe.domain.AiCategories.INTERACTION to SegmentAction.NOTIFY,
    com.vayunmathur.youpipe.domain.AiCategories.INTRO to SegmentAction.NOTIFY,
    com.vayunmathur.youpipe.domain.AiCategories.OUTRO to SegmentAction.NOTIFY,
    com.vayunmathur.youpipe.domain.AiCategories.PREVIEW to SegmentAction.NOTIFY,
    com.vayunmathur.youpipe.domain.AiCategories.MUSIC_OFFTOPIC to SegmentAction.OFF,
    com.vayunmathur.youpipe.domain.AiCategories.FILLER to SegmentAction.OFF,
)

internal fun parseSegmentAction(raw: String?): SegmentAction = when (raw) {
    "skip" -> SegmentAction.SKIP
    "notify" -> SegmentAction.NOTIFY
    else -> SegmentAction.OFF
}

internal fun SegmentAction.storageValue(): String = when (this) {
    SegmentAction.SKIP -> "skip"
    SegmentAction.NOTIFY -> "notify"
    SegmentAction.OFF -> "off"
}
