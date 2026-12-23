package com.vayunmathur.youpipe.ui

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.vayunmathur.library.log.Log
import com.vayunmathur.youpipe.platform.CastPlayback

/**
 * Where a (re)built media item starts. The first build for a video starts at the
 * stored resume point ([resumePositionMs]); every later rebuild (quality or
 * language change re-runs the media-item effect) keeps the live playhead
 * ([currentPositionMs]) instead. Pure so it is unit-testable.
 */
internal fun mediaItemStartPositionMs(
    started: Boolean,
    resumePositionMs: Long,
    currentPositionMs: Long,
): Long = if (started) currentPositionMs.coerceAtLeast(0L) else resumePositionMs.coerceAtLeast(0L)

/**
 * True when [PlaybackService] is already playing/prepared on [targetVideoId] and we should
 * seamlessly re-attach instead of calling `setMediaItem` + `prepare()`.
 *
 * On first attach (`!started`), any non-IDLE player already on [targetVideoId] is reused verbatim.
 * After attach (`started`), re-runs of the effect whose `(videoUrl, audioUrl)` match
 * [lastAppliedStreamKey] also skip re-preparing so reopening or recomposing never restarts playback.
 */
internal fun shouldSkipMediaItemPrepare(
    started: Boolean,
    currentMediaId: String?,
    playbackState: Int,
    targetVideoId: Long,
    currentStreamKey: Pair<String, String?>,
    lastAppliedStreamKey: Pair<String, String?>?,
): Boolean {
    val sameLiveVideo = currentMediaId == targetVideoId.toString() && playbackState != Player.STATE_IDLE
    if (!sameLiveVideo) return false
    if (!started) return true
    return currentStreamKey == lastAppliedStreamKey
}

/** Builds the media item (audio URI in metadata extras, subtitle configs) and prepares it. */
@Composable
internal fun VideoPlayerMediaItemEffect(
    controller: MediaController?,
    currentVideoStream: VideoStream,
    currentAudioStream: AudioStream?,
    videoInfo: VideoInfo,
    subtitles: List<SubtitleTrack>,
    timeWatched: Long,
    startedState: MutableState<Boolean>,
) {
    val lastAppliedStreamKeyState = remember(videoInfo.videoID) {
        mutableStateOf<Pair<String, String?>?>(null)
    }
    // Key on videoID rather than title/author so AI honest-title arrival or original-title
    // toggles do not tear down and re-prepare an active ExoPlayer/SABR session.
    LaunchedEffect(controller, videoInfo.videoID, currentVideoStream, currentAudioStream, subtitles) {
        val player = controller ?: return@LaunchedEffect

        // Ensure video track is enabled whenever the foreground player attaches.
        try {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                .build()
        } catch (e: IllegalStateException) {
            Log.dev("YouPipePlayer", "Failed to re-enable video track on attach", e)
        }

        val streamKey = currentVideoStream.url to currentAudioStream?.url
        // Seamless re-attach when reopening the video already playing in PlaybackService:
        // keep the live stream running without re-preparing or audio/video stutter.
        if (shouldSkipMediaItemPrepare(
                started = startedState.value,
                currentMediaId = player.currentMediaItem?.mediaId,
                playbackState = player.playbackState,
                targetVideoId = videoInfo.videoID,
                currentStreamKey = streamKey,
                lastAppliedStreamKey = lastAppliedStreamKeyState.value,
            )
        ) {
            startedState.value = true
            lastAppliedStreamKeyState.value = streamKey
            CastPlayback.update {
                it.copy(
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = player.duration.coerceAtLeast(0L),
                    playing = player.isPlaying,
                )
            }
            return@LaunchedEffect
        }

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(videoInfo.name)
            .setArtist(videoInfo.author)

        currentAudioStream?.let { audio ->
            val extras = Bundle().apply {
                putString("extra_audio_uri", audio.url)
                putString("extra_audio_track_id", audio.audioTrackId)
                // Parse itag from sabr:// URL for direct selection
                try {
                    val aUri = audio.url.toUri()
                    aUri.getQueryParameter("a")?.toIntOrNull()?.let { putInt("extra_audio_itag", it) }
                } catch (e: IllegalArgumentException) {
                    Log.dev("YouPipeSabr", "Failed to parse audio itag from ${audio.url}", e)
                }
            }
            metadataBuilder.setExtras(extras)
        }

        Log.dev("YouPipeSubs", "Building ${subtitles.size} subtitle configs")
        val subtitleConfigs = subtitles.map { sub ->
            Log.dev("YouPipeSubs", "Sub: lang=${sub.languageTag} mime=${sub.mimeType} url=${sub.url} auto=${sub.autoGenerated}")
            MediaItem.SubtitleConfiguration.Builder(sub.url.toUri())
                .setMimeType(sub.mimeType)
                .setLanguage(sub.languageTag)
                .setRoleFlags(if (sub.autoGenerated) C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND else C.ROLE_FLAG_CAPTION)
                .build()
        }

        val mediaItem = MediaItem.Builder()
            .setMediaId(videoInfo.videoID.toString())
            .setUri(currentVideoStream.url)
            .setSubtitleConfigurations(subtitleConfigs)
            .setMediaMetadata(metadataBuilder.build())
            .build()

        // Only the first build may start at the stored resume point: timeWatched is
        // the persisted history progress, which lags the live playhead (history is
        // written every 5 s and only while playing), so reusing it on a quality or
        // language rebuild seeks backwards — furthest after a seek made while paused,
        // which is never persisted until playback resumes. The TV media-item effect
        // keeps the current position on reloads for exactly this reason.
        val startAt = mediaItemStartPositionMs(startedState.value, timeWatched, player.currentPosition)
        startedState.value = true
        lastAppliedStreamKeyState.value = streamKey
        player.setMediaItem(mediaItem, startAt)
        player.prepare()
        CastPlayback.update { it.copy(positionMs = startAt) }
    }
}
