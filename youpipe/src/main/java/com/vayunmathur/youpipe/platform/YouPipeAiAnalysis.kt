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
import com.vayunmathur.youpipe.domain.StoryboardFrameset
import com.vayunmathur.youpipe.domain.TitleGenerator
import com.vayunmathur.youpipe.domain.TrainedModels
import com.vayunmathur.youpipe.domain.TranscriptCue
import com.vayunmathur.youpipe.domain.WatchFrameChoice
import com.vayunmathur.youpipe.nativeext.YouPipeNative
import com.vayunmathur.youpipe.network.TranscriptFetcher
import com.vayunmathur.youpipe.network.decodeHtml
import com.vayunmathur.youpipe.network.decodeVideoID
import com.vayunmathur.youpipe.network.extractStoryboardFrameUri
import com.vayunmathur.youpipe.network.getDeArrowBranding
import com.vayunmathur.youpipe.network.trustedThumbnailUrl
import com.vayunmathur.youpipe.network.trustedTimestampSeconds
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
 * pretrained T5 v5 clickbait gate and honest title rewriter
 * (`youpipe_title_t5_v5.bin` via Rust JNI, falling back to [ClickbaitAnalyzer]
 * / [TitleGenerator] on non-native JVM hosts), and representative frame.
 * Results are cached per hashed video id in [AiLabelCache] and published into
 * [YouPipeViewModel.VideoState].
 *
 * Fallback honesty: a video without captions gets chapter-title + title T5
 * analysis only (no sponsor reads are claimed) and
 * [YouPipeViewModel.VideoState.hasTranscript] stays false so the UI can
 * say why no sponsor skips are available.
 */

internal val aiLabelCacheByVm = java.util.WeakHashMap<YouPipeViewModel, AiLabelCache>()
internal val aiModelsByVm = java.util.WeakHashMap<YouPipeViewModel, TrainedModels?>()
internal val clickbaitInFlightByVm = java.util.WeakHashMap<YouPipeViewModel, MutableSet<Long>>()
private val aiCacheLock = Any()
private const val SB_V5_ASSET = "youpipe_sb_v5.bin"
private const val TITLE_T5_ASSET = "youpipe_title_t5_v5.bin"
internal const val TITLE_T5_GATE_THRESHOLD = 0.770f
private const val OPENING_TRANSCRIPT_MAX_CHARS = 950

@Volatile
private var sbV5Initialized: Boolean = false
private var sbV5Attempted: Boolean = false

@Volatile
private var titleT5Initialized: Boolean = false
private var titleT5Attempted: Boolean = false

internal fun isTitleT5ModelReady(): Boolean = titleT5Initialized

private val nativeAiJson = Json {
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

@Serializable
private data class TitleT5RequestPayload(
    @SerialName("orig_title") val origTitle: String,
    val channel: String,
    val chapters: List<String>,
    val opening: String,
)

@Serializable
internal data class TitleT5ResultPayload(
    val gateProb: Float,
    val shouldRewrite: Boolean,
    val honestTitle: String? = null,
)

@Serializable
internal data class TitleT5EnvelopePayload(
    val ok: Boolean,
    val data: TitleT5ResultPayload? = null,
    val error: String? = null,
)

internal fun parseSponsorBlockV5Response(payload: String): List<AiSegment>? = try {
    val envelope = nativeAiJson.decodeFromString<SbV5EnvelopePayload>(payload)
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

internal fun parseTitleT5Response(payload: String): TitleT5ResultPayload? = try {
    val envelope = nativeAiJson.decodeFromString<TitleT5EnvelopePayload>(payload)
    if (!envelope.ok || envelope.data == null) {
        Log.dev("YouPipeAi", "Title T5 v5 inference returned error: ${envelope.error}")
        null
    } else {
        envelope.data
    }
} catch (e: SerializationException) {
    Log.dev("YouPipeAi", "Failed to parse Title T5 v5 response", e)
    null
} catch (e: IllegalArgumentException) {
    Log.dev("YouPipeAi", "Failed to parse Title T5 v5 response", e)
    null
}

/** Joins the opening spoken cues up to [maxChars] characters for the T5 title rewriter. */
internal fun buildOpeningTranscript(
    cues: List<TranscriptCue>,
    maxChars: Int = OPENING_TRANSCRIPT_MAX_CHARS,
): String {
    if (cues.isEmpty() || maxChars <= 0) return ""
    val sb = StringBuilder(minOf(maxChars + 64, 1024))
    for (cue in cues) {
        val text = cue.text.trim()
        if (text.isEmpty()) continue
        if (sb.isNotEmpty()) sb.append(' ')
        sb.append(text)
        if (sb.length >= maxChars) break
    }
    return if (sb.length > maxChars) sb.substring(0, maxChars) else sb.toString()
}

internal fun YouPipeViewModel.aiLabelCache(): AiLabelCache =
    synchronized(aiCacheLock) { aiLabelCacheByVm.getOrPut(this) { AiLabelCache(getApplication()) } }

/** Non-blocking read of already-loaded legacy fallback AI models (never opens assets on the main thread). */
internal fun YouPipeViewModel.cachedAiModels(): TrainedModels? =
    synchronized(aiCacheLock) { aiModelsByVm[this] }

/** Optional legacy fallback models (`youpipe_ai.bin`), loaded once per ViewModel when present. */
fun YouPipeViewModel.aiModels(): TrainedModels? {
    synchronized(aiCacheLock) {
        if (aiModelsByVm.containsKey(this)) return aiModelsByVm[this]
    }
    val models = try {
        getApplication<Application>().assets.open("youpipe_ai.bin").use { stream ->
            TrainedModels.parse(stream.readBytes())
        }
    } catch (e: java.io.IOException) {
        Log.dev("YouPipeAi", "Legacy youpipe_ai.bin not bundled (using native v5 models)", e)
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

/**
 * Loads `youpipe_title_t5_v5.bin` into the native Rust engine once per process.
 * Returns false cleanly on JVM test hosts where the native library is absent.
 */
internal fun YouPipeViewModel.ensureTitleT5Model(): Boolean {
    synchronized(aiCacheLock) {
        if (titleT5Attempted) return titleT5Initialized
        titleT5Attempted = true
    }
    if (!YouPipeNative.available) {
        return false
    }
    val loaded = try {
        val bytes = getApplication<Application>().assets.open(TITLE_T5_ASSET).use { it.readBytes() }
        YouPipeNative.initTitleModel(bytes)
    } catch (e: java.io.IOException) {
        Log.error("YouPipeAi", "Failed to load $TITLE_T5_ASSET", e)
        false
    } catch (e: UnsatisfiedLinkError) {
        Log.dev("YouPipeAi", "Native Title T5 v5 bridge unavailable", e)
        false
    }
    synchronized(aiCacheLock) {
        titleT5Initialized = loaded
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
        val responseJson = YouPipeNative.detectSponsorSegmentsJson(nativeAiJson.encodeToString(request))
        parseSponsorBlockV5Response(responseJson)
    } catch (e: UnsatisfiedLinkError) {
        Log.dev("YouPipeAi", "Native SponsorBlock v5 call unavailable", e)
        null
    }
}

private fun rewriteTitleV5(
    origTitle: String,
    channel: String,
    chapters: List<String>,
    opening: String,
): ClickbaitResult? {
    if (!titleT5Initialized || origTitle.isBlank()) return null
    val request = TitleT5RequestPayload(
        origTitle = origTitle,
        channel = channel,
        chapters = chapters,
        opening = opening,
    )
    return try {
        val responseJson = YouPipeNative.rewriteTitleJson(nativeAiJson.encodeToString(request))
        val parsed = parseTitleT5Response(responseJson) ?: return null
        ClickbaitResult(
            score = parsed.gateProb,
            honestTitle = if (parsed.shouldRewrite) parsed.honestTitle else null,
        )
    } catch (e: UnsatisfiedLinkError) {
        Log.dev("YouPipeAi", "Native Title T5 v5 call unavailable", e)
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
        val cached = aiLabelCache().read(videoID)
        ensureActive()
        if (cached != null) {
            publishAiLabels(videoID, cached)
            return@launch
        }
        val hasSbV5 = ensureSponsorBlockV5Model()
        val hasTitleV5 = ensureTitleT5Model()
        val models = if (!hasSbV5 || !hasTitleV5) aiModels() else null
        if (models == null && !hasSbV5 && !hasTitleV5) {
            videoStateMutable.update { it.copy(aiAnalyzed = true) }
            return@launch
        }
        val needTranscript = aiSponsorEnabledNow() || clickbaitEnabledNow()
        val cues = if (needTranscript) TranscriptFetcher.fetchTranscript(subtitles) else null
        ensureActive()
        val labels = computeAiLabels(
            models = models,
            hasSbV5 = hasSbV5,
            hasTitleV5 = hasTitleV5,
            cues = cues,
            chapters = chapters,
            durationMs = durationSeconds * 1000,
            title = title,
            channel = channel,
        )
        aiLabelCache().write(videoID, labels)
        ensureActive()
        publishAiLabels(videoID, labels)
    }
}

internal fun YouPipeViewModel.publishAiLabels(
    videoID: Long,
    labels: AiLabelCache.AiLabels,
) {
    videoStateMutable.update { state ->
        if (state.videoId != null && state.videoId != videoID) {
            state
        } else {
            state.copy(
                sponsorSegments = labels.segments,
                clickbait = labels.clickbait,
                representativeFrame = labels.frame,
                hasTranscript = labels.hasTranscript,
                aiAnalyzed = true,
            )
        }
    }
    labels.clickbait?.let { clickbait ->
        clickbaitCacheMutable.update { cache -> cache + (videoID to clickbait) }
    }
}

private fun computeAiLabels(
    models: TrainedModels?,
    hasSbV5: Boolean,
    hasTitleV5: Boolean,
    cues: List<TranscriptCue>?,
    chapters: List<VideoChapter>,
    durationMs: Long,
    title: String,
    channel: String,
): AiLabelCache.AiLabels {
    val chapterPairs = chapters.map { it.time to it.title }
    val chapterTitles = chapters.map { it.title }
    val chapterPreviews = chapters.map { it.time to it.previewURL }
    if (cues != null) {
        val nativeSegments = if (hasSbV5) {
            detectSponsorSegmentsV5(cues, chapters, durationMs, title, channel)
        } else {
            null
        }
        val segments = nativeSegments
            ?: models?.let { SponsorSegmentDetector.detect(it, cues, durationMs) }.orEmpty()
        val clickbait = (
            if (hasTitleV5) {
                rewriteTitleV5(title, channel, chapterTitles, buildOpeningTranscript(cues))
            } else {
                null
            }
            ) ?: models?.let { trained ->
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
    // a T5/honest title and a real frame, but no sponsor reads are claimed.
    val pseudoCues = chapters.map {
        TranscriptCue(it.time.toLong(), it.time.toLong() + 5_000, it.title)
    }
    val segments = models?.let { trained ->
        SponsorSegmentDetector.detect(trained, pseudoCues, durationMs)
            .filter { it.category != AiCategories.SPONSOR }
    }.orEmpty()
    val clickbait = (
        if (hasTitleV5) {
            rewriteTitleV5(title, channel, chapterTitles, "")
        } else {
            null
        }
        ) ?: models?.let { trained ->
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

/**
 * Launches off-main clickbait scoring for [videos] on [Dispatchers.Default], deduplicated
 * against both [YouPipeViewModel.clickbaitCache] and the per-ViewModel in-flight set so
 * recompositions and concurrent screen updates never double-score.
 */
fun YouPipeViewModel.scoreClickbaitForVideosAsync(videos: List<com.vayunmathur.youpipe.ui.VideoInfo>) {
    if (videos.isEmpty()) return
    val needsWork = synchronized(aiCacheLock) {
        val cached = clickbaitCacheMutable.value
        val inFlight = clickbaitInFlightByVm[this]
        videos.any { it.videoID !in cached && (inFlight == null || it.videoID !in inFlight) }
    }
    if (!needsWork) return
    viewModelScope.launch(Dispatchers.Default) {
        scoreClickbaitForVideos(videos)
    }
}

/** Scores and rewrites feed titles locally with the T5 v5 gate + rewriter (no network, no transcript). */
fun YouPipeViewModel.scoreClickbaitForVideos(videos: List<com.vayunmathur.youpipe.ui.VideoInfo>) {
    scoreClickbaitForVideosInternal(videos)
}

internal fun YouPipeViewModel.scoreClickbaitForVideosInternal(
    videos: List<com.vayunmathur.youpipe.ui.VideoInfo>,
    isEnabled: () -> Boolean = { clickbaitEnabledNow() },
    labelCache: AiLabelCache = aiLabelCache(),
    hasNativeT5: () -> Boolean = { ensureTitleT5Model() },
    rewriteFeedTitle: (origTitle: String, channel: String) -> ClickbaitResult? = { title, channel ->
        rewriteTitleV5(origTitle = title, channel = channel, chapters = emptyList(), opening = "")
    },
    fallbackModels: () -> TrainedModels? = { aiModels() },
) {
    if (videos.isEmpty() || !isEnabled()) return
    val inFlight = synchronized(aiCacheLock) {
        clickbaitInFlightByVm.getOrPut(this) { HashSet() }
    }
    val claimed = synchronized(aiCacheLock) {
        val cached = clickbaitCacheMutable.value
        val toScore = mutableListOf<com.vayunmathur.youpipe.ui.VideoInfo>()
        for (video in videos) {
            val id = video.videoID
            if (id !in cached && inFlight.add(id)) {
                toScore.add(video)
            }
        }
        toScore
    }
    if (claimed.isEmpty()) return
    try {
        val remaining = mutableListOf<com.vayunmathur.youpipe.ui.VideoInfo>()
        val fromDisk = mutableMapOf<Long, ClickbaitResult>()
        for (video in claimed) {
            val cachedClickbait = labelCache.read(video.videoID)?.clickbait
            if (cachedClickbait != null) {
                fromDisk[video.videoID] = cachedClickbait
            } else {
                remaining.add(video)
            }
        }
        if (fromDisk.isNotEmpty()) {
            clickbaitCacheMutable.update { cache -> cache + fromDisk }
        }
        if (remaining.isEmpty()) return
        if (hasNativeT5()) {
            for (video in remaining) {
                val result = rewriteFeedTitle(
                    video.name.decodeHtml(),
                    video.author.decodeHtml(),
                ) ?: continue
                clickbaitCacheMutable.update { cache ->
                    if (video.videoID in cache) cache else cache + (video.videoID to result)
                }
            }
            return
        }
        val models = fallbackModels() ?: return
        clickbaitCacheMutable.update { cache ->
            val updates = remaining
                .filter { it.videoID !in cache }
                .associate { video ->
                    video.videoID to ClickbaitResult(score = ClickbaitAnalyzer.scoreTitle(models, video.name))
                }
            if (updates.isEmpty()) cache else cache + updates
        }
    } finally {
        synchronized(aiCacheLock) {
            claimed.forEach { inFlight.remove(it.videoID) }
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

/** Fetches DeArrow local frame URLs (from static R2 timestamps) for feed/watch display. */
fun YouPipeViewModel.fetchDeArrowThumbnailsForVideos(
    videoIds: List<Long>,
    durationsById: Map<Long, Long> = emptyMap(),
) {
    val fresh = videoIds.distinct().filter { it !in deArrowThumbnailCacheMutable.value }
    if (fresh.isEmpty()) return
    fresh.forEach { id ->
        viewModelScope.launch(Dispatchers.IO) {
            val durationSeconds = durationsById[id]?.takeIf { it > 0L }?.toDouble()
            val url = getDeArrowBranding(id)?.trustedThumbnailUrl(id, durationSeconds)
            deArrowThumbnailCacheMutable.update { cache ->
                if (id in cache) cache else cache + (id to url)
            }
        }
    }
}

/**
 * Resolves the watched video's DeArrow frame using nearby chapter previews or a locally cropped
 * YouTube storyboard sprite-sheet tile when available, falling back cleanly to `hq{1,2,3}.jpg`.
 */
fun YouPipeViewModel.fetchDeArrowWatchThumbnail(
    videoId: Long,
    durationSeconds: Long,
    chapters: List<VideoChapter>,
    storyboards: List<StoryboardFrameset>,
) {
    viewModelScope.launch(Dispatchers.IO) {
        val branding = getDeArrowBranding(videoId)
        val timestampSeconds = branding?.trustedTimestampSeconds()
        if (timestampSeconds == null) {
            deArrowThumbnailCacheMutable.update { it + (videoId to null) }
            return@launch
        }
        val effectiveDuration = durationSeconds.takeIf { it > 0L }?.toDouble()
            ?: branding.videoDuration?.takeIf { it.isFinite() && it > 0.0 }
        val targetMs = (timestampSeconds * 1_000.0).toLong()
        val chapterPreviews = chapters.map { it.time to it.previewURL }
        when (
            val choice = FramePicker.pickWatchFrame(
                videoId = decodeVideoID(videoId),
                targetTimestampMs = targetMs,
                durationSeconds = effectiveDuration,
                chapterPreviews = chapterPreviews,
                storyboards = storyboards,
            )
        ) {
            is WatchFrameChoice.DirectUrl -> {
                deArrowThumbnailCacheMutable.update { it + (videoId to choice.url) }
            }
            is WatchFrameChoice.StoryboardTile -> {
                deArrowThumbnailCacheMutable.update { cache ->
                    if (cache[videoId] != null) cache else cache + (videoId to choice.fallbackUrl)
                }
                val croppedUri = extractStoryboardFrameUri(
                    cacheDir = getApplication<Application>().cacheDir,
                    videoId = videoId,
                    crop = choice.crop,
                )
                deArrowThumbnailCacheMutable.update {
                    it + (videoId to (croppedUri ?: choice.fallbackUrl))
                }
            }
        }
    }
}
