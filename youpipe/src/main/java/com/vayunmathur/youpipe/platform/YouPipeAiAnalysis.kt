package com.vayunmathur.youpipe.platform

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.youpipe.data.AiLabelCache
import com.vayunmathur.youpipe.domain.AiCategories
import com.vayunmathur.youpipe.domain.ClickbaitAnalyzer
import com.vayunmathur.youpipe.domain.ClickbaitResult
import com.vayunmathur.youpipe.domain.FramePicker
import com.vayunmathur.youpipe.domain.SegmentAction
import com.vayunmathur.youpipe.domain.SponsorSegmentDetector
import com.vayunmathur.youpipe.domain.TitleGenerator
import com.vayunmathur.youpipe.domain.TrainedModels
import com.vayunmathur.youpipe.domain.TranscriptCue
import com.vayunmathur.youpipe.network.TranscriptFetcher
import com.vayunmathur.youpipe.network.getDeArrowBranding
import com.vayunmathur.youpipe.network.trustedThumbnailUrl
import com.vayunmathur.youpipe.ui.SubtitleTrack
import com.vayunmathur.youpipe.ui.VideoChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * On-device AI analysis for one playing video: transcript → sponsor
 * segments, clickbait score, generated title and representative frame,
 * all scored by the trained [TrainedModels] bundled in assets. The only
 * network steps are fetching the caption file the extractor already
 * resolved and (separately) DeArrow thumbnail frames. Results are cached
 * per hashed video id in [AiLabelCache] and published into
 * [YouPipeViewModel.VideoState].
 *
 * Fallback honesty: a video without captions gets chapter-title analysis
 * only (no sponsor reads are claimed) and
 * [YouPipeViewModel.VideoState.hasTranscript] stays false so the UI can
 * say why no sponsor skips are available. A missing/corrupt model asset
 * disables analysis entirely rather than guessing.
 */

internal val aiLabelCacheByVm = java.util.WeakHashMap<YouPipeViewModel, AiLabelCache>()
internal val aiModelsByVm = java.util.WeakHashMap<YouPipeViewModel, TrainedModels?>()
private val aiCacheLock = Any()

internal fun YouPipeViewModel.aiLabelCache(): AiLabelCache =
    synchronized(aiCacheLock) { aiLabelCacheByVm.getOrPut(this) { AiLabelCache(getApplication()) } }

/** Non-blocking read of already-loaded AI models (never opens assets on the main thread). */
internal fun YouPipeViewModel.cachedAiModels(): TrainedModels? =
    synchronized(aiCacheLock) { aiModelsByVm[this] }

/** The bundled trained models, loaded once per ViewModel; null when the asset is unusable. */
fun YouPipeViewModel.aiModels(): TrainedModels? {
    synchronized(aiCacheLock) {
        if (aiModelsByVm.containsKey(this)) return aiModelsByVm[this]
    }
    val models = try {
        getApplication<Application>().assets.open("youpipe_ai.bin").use { stream ->
            TrainedModels.parse(stream.readBytes())
        }
    } catch (e: java.io.IOException) {
        Log.error("YouPipeAi", "Failed to load youpipe_ai.bin", e)
        null
    }
    synchronized(aiCacheLock) {
        if (!aiModelsByVm.containsKey(this)) {
            aiModelsByVm[this] = models
        }
        return aiModelsByVm[this]
    }
}

/** Launches (or reuses) the AI analysis for [videoID]; safe to call on every video load. */
fun YouPipeViewModel.launchAiAnalysis(
    videoID: Long,
    subtitles: List<SubtitleTrack>,
    chapters: List<VideoChapter>,
    durationSeconds: Long,
    title: String,
) {
    sponsorJob?.cancel()
    sponsorJob = viewModelScope.launch(Dispatchers.Default) {
        val models = aiModels()
        val cached = aiLabelCache().read(videoID)
        ensureActive()
        if (cached != null) {
            publishAiLabels(cached)
            return@launch
        }
        if (models == null) {
            videoStateMutable.update { it.copy(aiAnalyzed = true) }
            return@launch
        }
        val cues = if (aiSponsorEnabledNow()) TranscriptFetcher.fetchTranscript(subtitles) else null
        ensureActive()
        val labels = computeAiLabels(models, cues, chapters, durationSeconds * 1000, title)
        aiLabelCache().write(videoID, labels)
        ensureActive()
        publishAiLabels(labels)
    }
}

private fun YouPipeViewModel.publishAiLabels(labels: AiLabelCache.AiLabels) {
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

private fun computeAiLabels(
    models: TrainedModels,
    cues: List<TranscriptCue>?,
    chapters: List<VideoChapter>,
    durationMs: Long,
    title: String,
): AiLabelCache.AiLabels {
    val chapterPairs = chapters.map { it.time to it.title }
    val chapterPreviews = chapters.map { it.time to it.previewURL }
    if (cues != null) {
        val segments = SponsorSegmentDetector.detect(models, cues, durationMs)
        val generated = TitleGenerator.generate(models, title, chapterPairs, cues, segments, durationMs)
        return AiLabelCache.AiLabels(
            segments = segments,
            clickbait = ClickbaitResult(
                score = ClickbaitAnalyzer.scoreTitle(models, title),
                honestTitle = generated
                    ?: ClickbaitAnalyzer.honestTitle(models, chapterPairs, cues, segments, durationMs),
            ),
            frame = FramePicker.pick(chapterPairs, chapterPreviews, segments, durationMs),
            hasTranscript = true,
        )
    }
    // No captions: chapters are the only timed text available. Their titles still yield
    // a generated/honest title and a real frame, but no sponsor reads are claimed.
    val pseudoCues = chapters.map {
        TranscriptCue(it.time.toLong(), it.time.toLong() + 5_000, it.title)
    }
    val segments = SponsorSegmentDetector.detect(models, pseudoCues, durationMs)
        .filter { it.category != AiCategories.SPONSOR }
    val honestTitle = ClickbaitAnalyzer.honestTitle(
        models, chapterPairs, emptyList(), segments, durationMs,
    )
    return AiLabelCache.AiLabels(
        segments = segments,
        clickbait = ClickbaitResult(
            score = ClickbaitAnalyzer.scoreTitle(models, title),
            honestTitle = honestTitle,
        ),
        frame = FramePicker.pick(chapterPairs, chapterPreviews, segments, durationMs),
        hasTranscript = false,
    )
}

private suspend fun YouPipeViewModel.aiSponsorEnabledNow(): Boolean =
    DataStoreUtils.getInstance(getApplication()).getBooleanAwait("ai_sponsor_enabled", true)

/** Scores feed titles locally with the trained clickbait model (no network, no transcript). */
fun YouPipeViewModel.scoreClickbaitForVideos(videos: List<com.vayunmathur.youpipe.ui.VideoInfo>) {
    if (!clickbaitEnabledNow()) return
    val models = aiModels() ?: return
    val fresh = videos.filter { it.videoID !in clickbaitCacheMutable.value }
    if (fresh.isEmpty()) return
    clickbaitCacheMutable.update { cache ->
        cache + fresh.associate { video ->
            video.videoID to ClickbaitResult(score = ClickbaitAnalyzer.scoreTitle(models, video.name))
        }
    }
}

internal fun YouPipeViewModel.clickbaitEnabledNow(): Boolean =
    DataStoreUtils.getInstance(getApplication()).getBoolean("ai_clickbait_enabled", true)

/** Default per-category playback actions for a fresh install. */
fun defaultSegmentActions(): Map<String, SegmentAction> = mapOf(
    AiCategories.SPONSOR to SegmentAction.SKIP,
    AiCategories.SELFPROMO to SegmentAction.SKIP,
    AiCategories.INTERACTION to SegmentAction.NOTIFY,
    AiCategories.INTRO to SegmentAction.NOTIFY,
    AiCategories.OUTRO to SegmentAction.NOTIFY,
    AiCategories.PREVIEW to SegmentAction.NOTIFY,
    AiCategories.MUSIC_OFFTOPIC to SegmentAction.OFF,
    AiCategories.FILLER to SegmentAction.OFF,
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

/** Fetches DeArrow thumbnail URLs (community frames) for feed/watch display. */
fun YouPipeViewModel.fetchDeArrowThumbnailsForVideos(videoIds: List<Long>) {
    val fresh = videoIds.filter { it !in deArrowThumbnailCacheMutable.value }
    if (fresh.isEmpty()) return
    fresh.forEach { id ->
        viewModelScope.launch(Dispatchers.IO) {
            val url = getDeArrowBranding(id)?.trustedThumbnailUrl(id)
            deArrowThumbnailCacheMutable.update { it + (id to url) }
        }
    }
}
