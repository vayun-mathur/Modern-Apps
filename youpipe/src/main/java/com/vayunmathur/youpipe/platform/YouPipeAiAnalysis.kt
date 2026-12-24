package com.vayunmathur.youpipe.platform

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.youpipe.data.AiLabelCache
import com.vayunmathur.youpipe.domain.AiCategories
import com.vayunmathur.youpipe.domain.AiSegment
import com.vayunmathur.youpipe.domain.ClickbaitAnalyzer
import com.vayunmathur.youpipe.domain.ClickbaitResult
import com.vayunmathur.youpipe.domain.FramePicker
import com.vayunmathur.youpipe.domain.SegmentAction
import com.vayunmathur.youpipe.domain.SponsorSegmentDetector
import com.vayunmathur.youpipe.domain.TitleGenerator
import com.vayunmathur.youpipe.domain.TrainedModels
import com.vayunmathur.youpipe.domain.TranscriptCue
import com.vayunmathur.youpipe.nativeext.YouPipeNative
import com.vayunmathur.youpipe.network.TranscriptFetcher
import com.vayunmathur.youpipe.network.getDeArrowBranding
import com.vayunmathur.youpipe.network.trustedThumbnailUrl
import com.vayunmathur.youpipe.ui.SubtitleTrack
import com.vayunmathur.youpipe.ui.VideoChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * On-device AI analysis for one playing video: transcript → SponsorBlock v5
 * neural sequence tagger (`youpipe_sb_v5.bin` via Rust JNI, with pure-Kotlin
 * [SponsorSegmentDetector] fallback when native code is unavailable), plus
 * clickbait score, honest title ranking (`youpipe_ai.bin`), and representative
 * frame. The only network steps are fetching the caption file the extractor
 * already resolved and (separately) DeArrow thumbnail frames. Results are
 * cached per hashed video id in [AiLabelCache] and published into
 * [YouPipeViewModel.VideoState].
 *
 * Fallback honesty: a video without captions gets chapter-title analysis
 * only (no sponsor reads are claimed) and
 * [YouPipeViewModel.VideoState.hasTranscript] stays false so the UI can
 * say why no sponsor skips are available.
 */

internal val aiLabelCacheByVm = java.util.WeakHashMap<YouPipeViewModel, AiLabelCache>()
internal val aiModelsByVm = java.util.WeakHashMap<YouPipeViewModel, TrainedModels?>()
private val aiCacheLock = Any()
private const val SB_V5_ASSET = "youpipe_sb_v5.bin"

@Volatile
private var sbV5Initialized: Boolean = false
private var sbV5Attempted: Boolean = false

private val sbV5Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
private data class SbV5CuePayload(
    @SerialName("start_sec") val startSec: Double,
    @SerialName("end_sec") val endSec: Double,
    val text: String,
)

@Serializable
private data class SbV5ChapterPayload(
    @SerialName("start_sec") val startSec: Double,
    val title: String,
)

@Serializable
private data class SbV5RequestPayload(
    val title: String,
    val channel: String,
    @SerialName("duration_sec") val durationSec: Double,
    val chapters: List<SbV5ChapterPayload>,
    val cues: List<SbV5CuePayload>,
)

@Serializable
internal data class SbV5SegmentPayload(
    val category: String,
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    val confidence: Float,
)

@Serializable
internal data class SbV5EnvelopePayload(
    val ok: Boolean,
    val data: List<SbV5SegmentPayload>? = null,
    val error: String? = null,
)

internal fun parseSponsorBlockV5Response(payload: String): List<AiSegment>? = try {
    val envelope = sbV5Json.decodeFromString<SbV5EnvelopePayload>(payload)
    if (!envelope.ok || envelope.data == null) {
        Log.dev("YouPipeAi", "SponsorBlock v5 inference returned error: ${envelope.error}")
        null
    } else {
        envelope.data.map { seg ->
            AiSegment(
                category = seg.category,
                startMs = seg.startMs,
                endMs = seg.endMs,
                confidence = seg.confidence,
            )
        }
    }
} catch (e: SerializationException) {
    Log.dev("YouPipeAi", "Failed to parse SponsorBlock v5 response", e)
    null
} catch (e: IllegalArgumentException) {
    Log.dev("YouPipeAi", "Failed to parse SponsorBlock v5 response", e)
    null
}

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

/**
 * Loads `youpipe_sb_v5.bin` into the native Rust engine once per process.
 * Returns false cleanly on JVM test hosts where the native library is absent.
 */
internal fun YouPipeViewModel.ensureSponsorBlockV5Model(): Boolean {
    synchronized(aiCacheLock) {
        if (sbV5Attempted) return sbV5Initialized
        sbV5Attempted = true
    }
    if (!YouPipeNative.available) {
        return false
    }
    val loaded = try {
        val bytes = getApplication<Application>().assets.open(SB_V5_ASSET).use { it.readBytes() }
        YouPipeNative.initSponsorBlockModel(bytes)
    } catch (e: java.io.IOException) {
        Log.error("YouPipeAi", "Failed to load $SB_V5_ASSET", e)
        false
    } catch (e: UnsatisfiedLinkError) {
        Log.dev("YouPipeAi", "Native SponsorBlock v5 bridge unavailable", e)
        false
    }
    synchronized(aiCacheLock) {
        sbV5Initialized = loaded
    }
    return loaded
}

private fun detectSponsorSegmentsV5(
    cues: List<TranscriptCue>,
    chapters: List<VideoChapter>,
    durationMs: Long,
    title: String,
    channel: String,
): List<AiSegment>? {
    if (!sbV5Initialized || cues.isEmpty() || durationMs <= 0L) return null
    val request = SbV5RequestPayload(
        title = title,
        channel = channel,
        durationSec = durationMs / 1000.0,
        chapters = chapters.map { SbV5ChapterPayload(it.time / 1000.0, it.title) },
        cues = cues.map { SbV5CuePayload(it.startMs / 1000.0, it.endMs / 1000.0, it.text) },
    )
    return try {
        val responseJson = YouPipeNative.detectSponsorSegmentsJson(sbV5Json.encodeToString(request))
        parseSponsorBlockV5Response(responseJson)
    } catch (e: UnsatisfiedLinkError) {
        Log.dev("YouPipeAi", "Native SponsorBlock v5 call unavailable", e)
        null
    }
}

/** Launches (or reuses) the AI analysis for [videoID]; safe to call on every video load. */
fun YouPipeViewModel.launchAiAnalysis(
    videoID: Long,
    subtitles: List<SubtitleTrack>,
    chapters: List<VideoChapter>,
    durationSeconds: Long,
    title: String,
    channel: String = "",
) {
    sponsorJob?.cancel()
    sponsorJob = viewModelScope.launch(Dispatchers.Default) {
        val hasSbV5 = ensureSponsorBlockV5Model()
        val models = aiModels()
        val cached = aiLabelCache().read(videoID)
        ensureActive()
        if (cached != null) {
            publishAiLabels(cached)
            return@launch
        }
        if (models == null && !hasSbV5) {
            videoStateMutable.update { it.copy(aiAnalyzed = true) }
            return@launch
        }
        val cues = if (aiSponsorEnabledNow()) TranscriptFetcher.fetchTranscript(subtitles) else null
        ensureActive()
        val labels = computeAiLabels(
            models = models,
            hasSbV5 = hasSbV5,
            cues = cues,
            chapters = chapters,
            durationMs = durationSeconds * 1000,
            title = title,
            channel = channel,
        )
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
    models: TrainedModels?,
    hasSbV5: Boolean,
    cues: List<TranscriptCue>?,
    chapters: List<VideoChapter>,
    durationMs: Long,
    title: String,
    channel: String,
): AiLabelCache.AiLabels {
    val chapterPairs = chapters.map { it.time to it.title }
    val chapterPreviews = chapters.map { it.time to it.previewURL }
    if (cues != null) {
        val nativeSegments = if (hasSbV5) {
            detectSponsorSegmentsV5(cues, chapters, durationMs, title, channel)
        } else {
            null
        }
        val segments = nativeSegments
            ?: models?.let { SponsorSegmentDetector.detect(it, cues, durationMs) }.orEmpty()
        val clickbait = models?.let { trained ->
            val generated = TitleGenerator.generate(trained, title, chapterPairs, cues, segments, durationMs)
            ClickbaitResult(
                score = ClickbaitAnalyzer.scoreTitle(trained, title),
                honestTitle = generated
                    ?: ClickbaitAnalyzer.honestTitle(trained, chapterPairs, cues, segments, durationMs),
            )
        }
        return AiLabelCache.AiLabels(
            segments = segments,
            clickbait = clickbait,
            frame = FramePicker.pick(chapterPairs, chapterPreviews, segments, durationMs),
            hasTranscript = true,
        )
    }
    // No captions: chapters are the only timed text available. Their titles still yield
    // a generated/honest title and a real frame, but no sponsor reads are claimed.
    val pseudoCues = chapters.map {
        TranscriptCue(it.time.toLong(), it.time.toLong() + 5_000, it.title)
    }
    val segments = models?.let { trained ->
        SponsorSegmentDetector.detect(trained, pseudoCues, durationMs)
            .filter { it.category != AiCategories.SPONSOR }
    }.orEmpty()
    val clickbait = models?.let { trained ->
        val honestTitle = ClickbaitAnalyzer.honestTitle(
            trained,
            chapterPairs,
            emptyList(),
            segments,
            durationMs,
        )
        ClickbaitResult(
            score = ClickbaitAnalyzer.scoreTitle(trained, title),
            honestTitle = honestTitle,
        )
    }
    return AiLabelCache.AiLabels(
        segments = segments,
        clickbait = clickbait,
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
