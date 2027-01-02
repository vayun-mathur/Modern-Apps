package com.vayunmathur.youpipe.platform

import com.vayunmathur.library.log.Log
import androidx.lifecycle.viewModelScope
import com.vayunmathur.youpipe.data.CachedRelatedVideo
import com.vayunmathur.youpipe.data.DownloadedVideo
import com.vayunmathur.youpipe.domain.StoryboardFrameset
import com.vayunmathur.youpipe.ui.AudioStream
import com.vayunmathur.youpipe.ui.Comment
import com.vayunmathur.youpipe.ui.SubtitleTrack
import com.vayunmathur.youpipe.ui.VideoChapter
import com.vayunmathur.youpipe.ui.VideoData
import com.vayunmathur.youpipe.ui.VideoInfo
import com.vayunmathur.youpipe.ui.VideoStream
import com.vayunmathur.youpipe.ui.fromHTML
import com.vayunmathur.youpipe.ui.getAudioCodecName
import com.vayunmathur.youpipe.ui.getVideoCodecName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import kotlin.time.Clock
import kotlin.time.toKotlinInstant
import com.vayunmathur.youpipe.network.channelURLtoID
import com.vayunmathur.youpipe.network.decodeHtml
import com.vayunmathur.youpipe.network.decodeVideoID
import com.vayunmathur.youpipe.network.sabr.SabrNgSessionStore
import com.vayunmathur.youpipe.network.toVideoInfo
import com.vayunmathur.youpipe.network.videoIDtoURL

private const val TAG = "YouPipeViewModel"
private const val MILLIS_PER_SECOND = 1000L
private const val FALLBACK_DOWNLOAD_WIDTH = 1920
private const val FALLBACK_DOWNLOAD_HEIGHT = 1080
private const val STREAM_FALLBACK_TTL_MS = 4L * 60L * 60L * 1000L
private const val STREAM_EXPIRE_SAFETY_MARGIN_MS = 5L * 60L * 1000L
private val STREAM_EXPIRE_REGEX = Regex("[?&]expire=(\\d+)")

/**
 * True when cached remote streams have aged past their `expire=` timestamp (with safety margin)
 * or the fallback TTL so reopening a video after a long pause fetches fresh URLs instead of
 * handing expired links to ExoPlayer. Local downloaded files never expire.
 */
internal fun areStreamsExpired(
    videoStreams: List<VideoStream>,
    audioStreams: List<AudioStream>,
    loadedAtMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    if (videoStreams.isEmpty()) return true
    val urls = videoStreams.map { it.url } + audioStreams.map { it.url }
    val allLocal = urls.all { url ->
        !url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true) &&
            !url.startsWith("sabr://", ignoreCase = true)
    }
    if (allLocal) return false

    val earliestExpireSec = urls.mapNotNull { url ->
        STREAM_EXPIRE_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }.minOrNull()
    if (earliestExpireSec != null) {
        return nowMs >= earliestExpireSec * MILLIS_PER_SECOND - STREAM_EXPIRE_SAFETY_MARGIN_MS
    }
    if (loadedAtMs <= 0L) return false
    return nowMs - loadedAtMs >= STREAM_FALLBACK_TTL_MS
}

fun YouPipeViewModel.loadVideo(videoID: Long, downloadedVideo: DownloadedVideo?) {
    val current = videoStateMutable.value
    val alreadyLoaded = current.videoId == videoID &&
        !current.error &&
        current.data != null &&
        current.videoStreams.isNotEmpty() &&
        !areStreamsExpired(current.videoStreams, current.audioStreams, current.loadedAtMs)
    val alreadyLoading = current.videoId == videoID && !current.error && videoJob?.isActive == true
    if (alreadyLoaded || alreadyLoading) {
        return
    }
    startVideoLoad(videoID, downloadedVideo, preserveExistingUi = false)
}

/**
 * Forces a fresh stream extraction for [videoID] after an expiry/403/SABR playback failure,
 * evicting any cached SABR info so ExoPlayer receives freshly signed URLs and tokens.
 */
fun YouPipeViewModel.reloadVideo(videoID: Long, downloadedVideo: DownloadedVideo?) {
    SabrNgSessionStore.evict(decodeVideoID(videoID))
    startVideoLoad(videoID, downloadedVideo, preserveExistingUi = true)
}

private fun YouPipeViewModel.startVideoLoad(
    videoID: Long,
    downloadedVideo: DownloadedVideo?,
    preserveExistingUi: Boolean,
) {
    videoJob?.cancel()
    sponsorJob?.cancel()
    if (!preserveExistingUi || videoStateMutable.value.videoId != videoID) {
        videoStateMutable.value = YouPipeViewModel.VideoState(videoId = videoID)
    } else {
        videoStateMutable.update { it.copy(error = false) }
    }

    videoJob = viewModelScope.launch {
        val url = videoIDtoURL(videoID)
        val youtubeService = ServiceList.YouTube
        // Broad catch is deliberate: the extractor throws across IO, parsing and
        // runtime failures, and every mode must land in error state, never crash.
        @Suppress("TooGenericExceptionCaught")
        suspend fun loadSafely() {
            try {
                loadVideoContent(videoID, downloadedVideo, url)
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                handleVideoLoadFailure(videoID, downloadedVideo, error)
                return
            }
            // Comments are optional: a failure here (disabled comments, network hiccup)
            // must not mark an already-loaded playable video as errored.
            try {
                loadComments(youtubeService, url)
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                Log.status(TAG, "Could not load comments", error)
            }
        }
        loadSafely()
    }
}

private suspend fun YouPipeViewModel.loadVideoContent(
    videoID: Long,
    downloadedVideo: DownloadedVideo?,
    url: String,
) {
    withContext(Dispatchers.IO) {
        val ex = ServiceList.YouTube.getStreamExtractor(url)
        ex.fetchPage()

        val streams = loadContentStreams(ex, downloadedVideo)
        val data = buildVideoData(ex)
        // Related videos are optional; upstream fetches them via
        // ExtractorHelper.getRelatedItemsOrLogError precisely so a failure here
        // cannot take down playback. Calling getRelatedItems() bare meant one bad
        // renderer surfaced as "Video load error" on a video that had extracted fine.
        val related = loadRelatedVideos(ex)

        videoStateMutable.update {
            it.copy(
                videoId = videoID,
                data = data,
                videoStreams = streams.videoStreams,
                audioStreams = streams.audioStreams,
                segments = streams.segments,
                subtitles = streams.subtitles,
                relatedVideos = related,
                loadedAtMs = System.currentTimeMillis(),
                storyboards = streams.storyboards,
            )
        }

        launchAiAnalysis(
            videoID,
            streams.subtitles,
            streams.segments,
            data.duration,
            data.title,
            data.author,
        )
        fetchDeArrowWatchThumbnail(videoID, data.duration, streams.segments, streams.storyboards)
        fetchDeArrowThumbnailsForVideos(
            related.map { it.videoID },
            related.associate { it.videoID to it.duration },
        )
        scoreClickbaitForVideosAsync(related)
        cacheRelatedVideos(videoID, related)
    }
}

private suspend fun YouPipeViewModel.loadContentStreams(
    ex: org.schabi.newpipe.extractor.stream.StreamExtractor,
    downloadedVideo: DownloadedVideo?,
): LoadedNetworkStreams {
    if (downloadedVideo != null) {
        val (videoList, audioList) = downloadedStreams(downloadedVideo)
        return LoadedNetworkStreams(videoList, audioList, emptyList(), emptyList(), emptyList())
    }
    return loadNetworkStreams(ex)
}

private fun buildVideoData(
    ex: org.schabi.newpipe.extractor.stream.StreamExtractor,
) = VideoData(
    ex.getName().decodeHtml(),
    ex.getViewCount(),
    ex.getLength(),
    // Live/upcoming videos may carry no upload date (extractor returns null);
    // fall back to now rather than failing a load that extracted fine.
    ex.getUploadDate()?.instant?.toKotlinInstant() ?: Clock.System.now(),
    ex.getThumbnails().firstOrNull()?.url.orEmpty(),
    ex.getUploaderName().decodeHtml(),
    channelURLtoID(ex.getUploaderUrl()),
    ex.getUploaderAvatars().firstOrNull()?.url.orEmpty(),
    ex.getDescription().getContent().fromHTML()
)

private suspend fun YouPipeViewModel.loadRelatedVideos(
    ex: org.schabi.newpipe.extractor.stream.StreamExtractor,
): List<VideoInfo> = try {
    ex.getRelatedItems()?.getItems()?.filterIsInstance<StreamInfoItem>()
        ?.mapNotNull { it.toVideoInfo() } ?: emptyList()
} catch (e: CancellationException) {
    throw e
} catch (error: Throwable) {
    Log.status("YouPipeViewModel", "Could not get related videos", error)
    emptyList()
}

private suspend fun YouPipeViewModel.cacheRelatedVideos(videoID: Long, related: List<VideoInfo>) {
    if (related.isEmpty()) return
    repository.recommendationStore.upsertCachedRelatedVideos(related.map {
        CachedRelatedVideo(
            sourceVideoID = videoID,
            videoItem = it,
            cachedAt = Clock.System.now()
        )
    })
}

private suspend fun YouPipeViewModel.loadComments(
    youtubeService: org.schabi.newpipe.extractor.StreamingService,
    url: String,
) {
    withContext(Dispatchers.IO) {
        val cex = youtubeService.getCommentsExtractor(url)
            ?: return@withContext
        cex.fetchPage()
        val comments = cex.getInitialPage().getItems().map { comment ->
            mapExtractorComment(comment)
        }
        videoStateMutable.update { it.copy(comments = comments) }
    }
}

private fun mapExtractorComment(
    c: org.schabi.newpipe.extractor.comments.CommentsInfoItem,
): Comment {
    val content = if (c.getCommentText().getType() == Description.HTML) {
        c.getCommentText().getContent().fromHTML()
    } else {
        c.getCommentText().getContent().decodeHtml()
    }
    return Comment(
        content,
        c.getUploaderName().orEmpty().decodeHtml(),
        c.getLikeCount(),
        0
    )
}

private suspend fun YouPipeViewModel.handleVideoLoadFailure(
    videoID: Long,
    downloadedVideo: DownloadedVideo?,
    error: Throwable,
) {
    if (downloadedVideo != null) {
        val video = downloadedVideo
        val data = VideoData(
            video.videoItem.name,
            video.videoItem.views,
            video.videoItem.duration,
            video.videoItem.uploadDate,
            video.videoItem.thumbnailURL,
            video.videoItem.author,
            "",
            "",
            ""
        )
        val (videoList, audioList) = downloadedStreams(video)
        val cachedLabels = withContext(Dispatchers.IO) { aiLabelCache().read(videoID) }
        val fallbackClickbait = cachedLabels?.clickbait ?: clickbaitCacheMutable.value[videoID]
        videoStateMutable.update {
            it.copy(
                videoId = videoID,
                data = data,
                videoStreams = videoList,
                audioStreams = audioList,
                sponsorSegments = cachedLabels?.segments ?: it.sponsorSegments,
                clickbait = fallbackClickbait ?: it.clickbait,
                representativeFrame = cachedLabels?.frame ?: it.representativeFrame,
                hasTranscript = cachedLabels?.hasTranscript ?: it.hasTranscript,
                aiAnalyzed = cachedLabels != null || it.aiAnalyzed,
            )
        }
        cachedLabels?.clickbait?.let { clickbait ->
            clickbaitCacheMutable.update { cache -> cache + (videoID to clickbait) }
        }
    } else {
        videoStateMutable.update { it.copy(videoId = videoID, error = true) }
        Log.error(TAG, "Video load error", error)
    }
}

private class LoadedNetworkStreams(
    val videoStreams: List<VideoStream>,
    val audioStreams: List<AudioStream>,
    val segments: List<VideoChapter>,
    val subtitles: List<SubtitleTrack>,
    val storyboards: List<StoryboardFrameset>,
)

private fun loadNetworkStreams(
    ex: org.schabi.newpipe.extractor.stream.StreamExtractor,
): LoadedNetworkStreams {
    val segments = ex.getStreamSegments().map {
        VideoChapter(
            (it.getStartTimeSeconds() * MILLIS_PER_SECOND).toInt(),
            it.getTitle(),
            it.getPreviewUrl(),
        )
    }
    val storyboards = try {
        ex.getFrames().map { frameset ->
            StoryboardFrameset(
                urls = frameset.urls,
                frameWidth = frameset.frameWidth,
                frameHeight = frameset.frameHeight,
                totalCount = frameset.totalCount,
                durationPerFrameMs = frameset.durationPerFrame,
                framesPerPageX = frameset.framesPerPageX,
                framesPerPageY = frameset.getFramesPerPageY(),
            )
        }
    } catch (error: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
        Log.status(TAG, "Could not parse storyboards", error)
        emptyList()
    }
    // Use TTML for playback (matching PipePipeExtractor): YouTube's TTML captions carry clean
    // timed <p> cues without WebVTT's rolling word-by-word ASR duplication, while TranscriptFetcher
    // rewrites the fmt query parameter to vtt for on-device AI analysis.
    val subtitles = try {
        ex.getSubtitles(
            org.schabi.newpipe.extractor.MediaFormat.TTML,
        ).map { it.toSubtitleTrack() }
    } catch (error: Exception) {
        Log.status(TAG, "Could not parse subtitles", error)
        emptyList()
    }
    val partition = partitionStreams(ex)
    val videoId = ex.getId()
    logStreamPartition(videoId, partition)
    registerSabrInfo(videoId, partition.sabrVideoOnly)

    val videoStreams = selectVideoStreams(ex, partition, videoId)
    val audioStreams = selectAudioStreams(partition, videoId)
    return LoadedNetworkStreams(videoStreams, audioStreams, segments, subtitles, storyboards)
}

private class StreamPartition(
    val progVideoOnly: List<org.schabi.newpipe.extractor.stream.VideoStream>,
    val progAudio: List<org.schabi.newpipe.extractor.stream.AudioStream>,
    val sabrVideoOnly: List<org.schabi.newpipe.extractor.stream.VideoStream>,
    val sabrAudio: List<org.schabi.newpipe.extractor.stream.AudioStream>,
)

private fun partitionStreams(
    ex: org.schabi.newpipe.extractor.stream.StreamExtractor,
): StreamPartition {
    val sabrMethod = org.schabi.newpipe.extractor.stream.DeliveryMethod.SABR
    val rawVideoOnly = ex.getVideoOnlyStreams()
    val rawAudio = ex.getAudioStreams()
    return StreamPartition(
        progVideoOnly = rawVideoOnly.filter { it.getDeliveryMethod() != sabrMethod },
        progAudio = rawAudio.filter { it.getDeliveryMethod() != sabrMethod },
        sabrVideoOnly = rawVideoOnly.filter { it.getDeliveryMethod() == sabrMethod },
        sabrAudio = rawAudio.filter { it.getDeliveryMethod() == sabrMethod },
    )
}

private fun logStreamPartition(videoId: String, partition: StreamPartition) {
    Log.dev(
        "YouPipeSabr",
        "video $videoId streams prog(v=${partition.progVideoOnly.size}," +
            "a=${partition.progAudio.size}) sabr(v=${partition.sabrVideoOnly.size}," +
            "a=${partition.sabrAudio.size})"
    )
}

private fun registerSabrInfo(
    videoId: String,
    sabrVideoOnly: List<org.schabi.newpipe.extractor.stream.VideoStream>,
) {
    // Register SABR session metadata for the playback service if present. The content
    // PoToken is minted at play time by createSourceSpec; prewarming it here regressed
    // SABR bootstrap.
    if (sabrVideoOnly.isEmpty()) return
    sabrVideoOnly.firstOrNull {
        it.getDeliveryMethodInfo() is
            org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrInfo
    }?.let {
        val sabrInfo = it.getDeliveryMethodInfo() as
            org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrInfo
        com.vayunmathur.youpipe.network.sabr.SabrNgSessionStore.putExtractorInfo(
            videoId, sabrInfo
        )
    }
}

private fun selectVideoStreams(
    ex: org.schabi.newpipe.extractor.stream.StreamExtractor,
    partition: StreamPartition,
    videoId: String,
): List<VideoStream> {
    if (partition.progVideoOnly.isEmpty() && partition.sabrVideoOnly.isEmpty()) {
        return ex.getVideoStreams().map { it.toDomain() }
            .groupBy { it.height }
            .map { (_, streamsAtRes) -> streamsAtRes.maxWith(videoStreamPreference) }
            .sortedByDescending { it.height }
    }
    // Combine progressive + SABR video-only, then keep exactly one stream
    // per resolution: highest fps wins, then best codec (av1 > vp9 > avc).
    // Do NOT filter >1080p.
    return (
        partition.progVideoOnly.map { it.toDomain() } +
            partition.sabrVideoOnly.map { it.toSabrDomain(videoId) }
        )
        .groupBy { it.height }
        .map { (_, streamsAtRes) -> streamsAtRes.maxWith(videoStreamPreference) }
        .sortedByDescending { it.height }
}

private fun selectAudioStreams(partition: StreamPartition, videoId: String): List<AudioStream> {
    if (partition.progVideoOnly.isEmpty() && partition.sabrVideoOnly.isEmpty()) {
        return emptyList()
    }
    // Audio: opus only (F-Droid friendly, higher quality). Filter before sort.
    val rawAudioCandidates = if (partition.progAudio.isNotEmpty()) {
        partition.progAudio.map { it.toDomain() }
    } else {
        partition.sabrAudio.map { it.toSabrDomain(videoId) }
    }
    return rawAudioCandidates
        .filter { it.codec == AUDIO_CODEC_OPUS }
        .let { opusList ->
            // Fallback to all if no opus (rare, but avoid empty track list)
            if (opusList.isEmpty()) rawAudioCandidates else opusList
        }
        .sortedWith(
            compareByDescending<AudioStream> { it.bitrate }
        )
}

private const val AUDIO_CODEC_OPUS = "opus"

/**
 * When a download completes while the user is on the video page, swap the
 * playable streams over to the on-disk copy (mirrors the original
 * `LaunchedEffect(downloadedVideo)` in VideoPage).
 */
fun YouPipeViewModel.applyDownloadedStreams(downloadedVideo: DownloadedVideo) {
    val (videoList, audioList) = downloadedStreams(downloadedVideo)
    val current = videoStateMutable.value
    if (current.videoStreams == videoList && current.audioStreams == audioList && current.segments.isEmpty()) {
        return
    }
    videoStateMutable.update { it.copy(videoStreams = videoList, audioStreams = audioList, segments = emptyList()) }
}

fun YouPipeViewModel.clearVideoError() {
    videoStateMutable.update { it.copy(error = false) }
}

/** Clears active playback metadata, preserved track selection, and cached video state on mini-player close. */
fun YouPipeViewModel.clearActivePlayback() {
    setActivePlayback(null)
    videoJob?.cancel()
    sponsorJob?.cancel()
    videoStateMutable.value = YouPipeViewModel.VideoState()
}

internal fun downloadedStreams(dv: DownloadedVideo): Pair<List<VideoStream>, List<AudioStream>> {
    val video = listOf(
        VideoStream(
            dv.filePath, FALLBACK_DOWNLOAD_WIDTH, FALLBACK_DOWNLOAD_HEIGHT, 0, 30, "Downloaded", "avc", 0L
        )
    )
    // Keep as opus for consistency with opus-only filter in UI
    val audio = if (dv.audioPath != null) listOf(AudioStream(dv.audioPath, 0, "Default", "opus", 0L)) else emptyList()
    return video to audio
}

internal fun org.schabi.newpipe.extractor.stream.VideoStream.toDomain() = VideoStream(
    getContent(), getWidth(), getHeight(), getBitrate(), getFps(), "${getHeight()}p",
    getVideoCodecName(getCodec() ?: ""), getItagItem()?.contentLength ?: 0L
)

internal fun org.schabi.newpipe.extractor.stream.VideoStream.toSabrDomain(videoId: String): VideoStream {
    val itag = getItagItem()?.id ?: 0
    val url = if (getDeliveryMethod() == org.schabi.newpipe.extractor.stream.DeliveryMethod.SABR) {
        "sabr://$videoId?v=$itag"
    } else {
        getContent()
    }
    return VideoStream(
        url, getWidth(), getHeight(), getBitrate(), getFps(), "${getHeight()}p",
        getVideoCodecName(getCodec() ?: ""), getItagItem()?.contentLength ?: 0L
    )
}

internal fun org.schabi.newpipe.extractor.stream.AudioStream.toDomain() = AudioStream(
    getContent(), getBitrate(), getAudioLocale()?.language ?: "Default",
    getAudioCodecName(getCodec() ?: ""), getItagItem()?.contentLength ?: 0L,
    audioTrackId = getAudioTrackId(),
    displayName = getAudioTrackName() ?: getAudioLocale()?.displayLanguage,
)

internal fun org.schabi.newpipe.extractor.stream.AudioStream.toSabrDomain(videoId: String): AudioStream {
    val itag = getItagItem()?.id ?: 0
    val url = if (getDeliveryMethod() == org.schabi.newpipe.extractor.stream.DeliveryMethod.SABR) {
        "sabr://$videoId?a=$itag"
    } else {
        getContent()
    }
    return AudioStream(
        url, getBitrate(),
        getAudioLocale()?.language ?: getAudioLocale()?.toLanguageTag() ?: "Default",
        getAudioCodecName(getCodec() ?: ""), getItagItem()?.contentLength ?: 0L,
        audioTrackId = getAudioTrackId(),
        displayName = getAudioTrackName() ?: getAudioLocale()?.displayLanguage,
    )
}

internal fun SubtitlesStream.toSubtitleTrack() = SubtitleTrack(
    url = getContent(),
    languageTag = getLanguageTag(),
    displayName = getDisplayLanguageName() + if (isAutoGenerated()) " (auto)" else "",
    autoGenerated = isAutoGenerated(),
    mimeType = getFormat()?.mimeType ?: "application/ttml+xml",
)

internal fun codecPriority(codec: String): Int = when (codec) {
    CODEC_AV1 -> CODEC_PRIORITY_AV1
    CODEC_VP9 -> CODEC_PRIORITY_VP9
    CODEC_AVC -> CODEC_PRIORITY_AVC
    else -> CODEC_PRIORITY_OTHER
}

private const val CODEC_AV1 = "av1"
private const val CODEC_VP9 = "vp9"
private const val CODEC_AVC = "avc"
private const val CODEC_PRIORITY_AV1 = 3
private const val CODEC_PRIORITY_VP9 = 2
private const val CODEC_PRIORITY_AVC = 1
private const val CODEC_PRIORITY_OTHER = 0

internal val videoStreamPreference: Comparator<VideoStream> =
    compareBy<VideoStream> { it.fps }.thenBy { codecPriority(it.codec) }
