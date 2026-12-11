package com.vayunmathur.uniflix.ui

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.domain.SubtitleTrack
import com.vayunmathur.uniflix.domain.VideoSource
import kotlinx.coroutines.delay

private const val TAG = "WatchPlayer"
private const val POSITION_POLL_MS = 300L
private const val RESOLUTION_MAX_WIDTH = 4096

/**
 * Playback-owned state for [WatchScreen]: the ExoPlayer lifecycle, transport
 * snapshots, cues, available rendition heights and the last player error.
 *
 * The player is rebuilt only when the resolved source changes (or [ticket]
 * bumps for retry); every per-player snapshot is keyed the same way so a
 * rebuild never shows the previous stream's position, cues or error.
 */
internal class WatchPlayerState(
    val player: ExoPlayer?,
    positionState: MutableLongState,
    bufferedState: MutableLongState,
    durationState: MutableLongState,
    playingState: MutableState<Boolean>,
    bufferingState: MutableState<Boolean>,
    draggingState: MutableState<Boolean>,
    cuesState: MutableState<List<Cue>>,
    heightsState: MutableState<List<Int>>,
    errorState: MutableState<String?>,
    textTracksState: MutableState<List<EmbeddedTextTrack>> = mutableStateOf(emptyList()),
    failureState: MutableState<PlaybackFailure?> = mutableStateOf(null),
    audioTracksState: MutableState<List<AudioTrackOption>> = mutableStateOf(emptyList()),
) {
    var positionMs: Long by positionState
    var bufferedMs: Long by bufferedState
    var durationMs: Long by durationState
    var isPlaying: Boolean by playingState
    var isBuffering: Boolean by bufferingState
    var isDragging: Boolean by draggingState
    var cues: List<Cue> by cuesState
    val videoHeights: List<Int> by heightsState

    /** Embedded manifest text tracks; empty when sidecars are present (they win). */
    val embeddedTextTracks: List<EmbeddedTextTrack> by textTracksState

    /** The last failure, classified; drives the one automatic provider fallback. */
    val lastFailure: PlaybackFailure? by failureState

    /** Audio tracks in the current stream, for the audio picker. */
    val audioTracks: List<AudioTrackOption> by audioTracksState
    var playerError: String? by errorState

    fun togglePlay() {
        val player = player ?: return
        if (player.isPlaying) player.pause() else player.play()
    }

    fun seekTo(position: Long) {
        player?.seekTo(position.coerceAtLeast(0L))
    }

    fun skipBy(deltaMs: Long) {
        val player = player ?: return
        val end = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + deltaMs).coerceIn(0L, end))
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun rememberWatchPlayerState(
    source: VideoSource?,
    startPositionMs: Long,
    selectedSubtitle: SubtitleTrack?,
    maxHeight: Int?,
    ticket: Int,
    onRelease: (positionMs: Long, durationMs: Long) -> Unit,
    selectedEmbeddedTextTrack: EmbeddedTextTrack? = null,
    onClearPosition: () -> Unit = {},
    selectedAudioTrack: AudioTrackOption? = null,
    sourceAddonId: String? = null,
): WatchPlayerState {
    val context = LocalContext.current

    // Unkeyed on purpose: play/pause intent survives player rebuilds.
    val playIntentState = remember { mutableStateOf(true) }

    // Keyed on the whole source plus the producing addon, not just its
    // URL: a re-resolve can return the same URL with fresh session headers
    // or licence terms, and an equal VideoSource from the next provider
    // must not retain the dead player (and its error) after a fallback.
    val player = remember(source, sourceAddonId, ticket) {
        if (source == null) {
            null
        } else {
            val httpFactory = DefaultHttpDataSource.Factory().apply {
                if (source.headers.isNotEmpty()) {
                    setDefaultRequestProperties(source.headers)
                }
            }
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(
                    DefaultMediaSourceFactory(context)
                        .setDataSourceFactory(httpFactory)
                        // Licence requests must share the media factory:
                        // Media3 otherwise builds a bare HTTP factory for
                        // the DRM callback and the stream's session headers
                        // never reach the licence server.
                        .setDrmSessionManagerProvider(
                            DefaultDrmSessionManagerProvider().apply {
                                setDrmHttpDataSourceFactory(httpFactory)
                            },
                        ),
                )
                .build()
                .apply {
                    val subtitleConfigs = source.subtitles.map { sub ->
                        MediaItem.SubtitleConfiguration.Builder(sub.url.toUri())
                            .setMimeType(subtitleMime(sub.url))
                            .setLanguage(sub.language.ifBlank { "en" })
                            .build()
                    }
                    setMediaItem(
                        MediaItem.Builder()
                            .setUri(source.streamUrl)
                            .apply { streamMimeType(source.streamUrl)?.let { setMimeType(it) } }
                            .setSubtitleConfigurations(subtitleConfigs)
                            .apply {
                                drmConfiguration(source.drm, source.headers)
                                    ?.let { setDrmConfiguration(it) }
                            }
                            .build(),
                        startPositionMs.coerceAtLeast(0L),
                    )
                    trackSelectionParameters = trackSelectionParameters.buildUpon().apply {
                        applySubtitleSelection(
                            hasSidecarSubtitles = source.subtitles.isNotEmpty(),
                            selectedSubtitle = selectedSubtitle,
                            selectedEmbedded = selectedEmbeddedTextTrack,
                        )
                        applyAudioSelection(selectedAudioTrack)
                        if (maxHeight != null) setMaxVideoSize(RESOLUTION_MAX_WIDTH, maxHeight)
                    }.build()
                    prepare()
                    // A rebuilt player (fallback/retry) must not auto-play
                    // over a viewer who had paused the previous one.
                    if (playIntentState.value) play()
                }
        }
    }

    val positionState = remember(source, sourceAddonId, ticket) { mutableLongStateOf(0L) }
    val bufferedState = remember(source, sourceAddonId, ticket) { mutableLongStateOf(0L) }
    val durationState = remember(source, sourceAddonId, ticket) { mutableLongStateOf(0L) }
    val playingState = remember(source, sourceAddonId, ticket) { mutableStateOf(true) }
    val bufferingState = remember(source, sourceAddonId, ticket) { mutableStateOf(true) }
    val draggingState = remember { mutableStateOf(false) }
    val cuesState = remember(source, sourceAddonId, ticket) { mutableStateOf(emptyList<Cue>()) }
    val heightsState = remember(source, sourceAddonId, ticket) { mutableStateOf(emptyList<Int>()) }
    val textTracksState = remember(source, sourceAddonId, ticket) { mutableStateOf(emptyList<EmbeddedTextTrack>()) }
    val errorState = remember(source, sourceAddonId, ticket) { mutableStateOf<String?>(null) }
    val failureState = remember(source, sourceAddonId, ticket) { mutableStateOf<PlaybackFailure?>(null) }
    val audioTracksState = remember(source, sourceAddonId, ticket) { mutableStateOf(emptyList<AudioTrackOption>()) }
    val renderedState = remember(source, sourceAddonId, ticket) { mutableStateOf(false) }
    val errorBeforeStartState = remember(source, sourceAddonId, ticket) { mutableStateOf(false) }
    val endedState = remember(source, sourceAddonId, ticket) { mutableStateOf(false) }

    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose {}
        playingState.value = player.isPlaying
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playingState.value = isPlaying
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playIntentState.value = playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                bufferingState.value = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    durationState.longValue = player.duration.coerceAtLeast(0L)
                }
                if (playbackState == Player.STATE_ENDED) endedState.value = true
            }

            override fun onRenderedFirstFrame() {
                renderedState.value = true
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.error(TAG, "Playback error: ${error.message}", error)
                if (!renderedState.value) errorBeforeStartState.value = true
                val failure = playbackFailure(error)
                AppMessages.show(failure.text)
                failureState.value = failure
                errorState.value = failure.text
            }

            override fun onTracksChanged(tracks: Tracks) {
                heightsState.value = tracks.groups
                    .filter { it.type == C.TRACK_TYPE_VIDEO }
                    .flatMap { group -> (0 until group.length).map { group.getTrackFormat(it).height } }
                    .filter { it > 0 }
                    .distinct()
                    .sortedDescending()
                // Sidecars win: embedded tracks are only surfaced (and only
                // selectable) when the source carries no sidecar subtitles.
                textTracksState.value =
                    if (source?.subtitles.isNullOrEmpty()) embeddedTextTracks(tracks) else emptyList()
                audioTracksState.value = audioTracks(tracks)
            }

            override fun onCues(cueGroup: CueGroup) {
                cuesState.value = cueGroup.cues
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            val position = player.currentPosition.coerceAtLeast(0L)
            val duration = player.duration.coerceAtLeast(0L)
            when (
                resumeDecision(
                    positionMs = position,
                    durationMs = duration,
                    hasRenderedFirstFrame = renderedState.value,
                    errorBeforePlaybackStarted = errorBeforeStartState.value,
                    playbackEnded = endedState.value,
                )
            ) {
                ResumeDecision.Save -> onRelease(position, duration)
                ResumeDecision.Clear -> onClearPosition()
                ResumeDecision.Skip -> Unit
            }
            player.release()
        }
    }

    LaunchedEffect(player, selectedSubtitle, selectedEmbeddedTextTrack, textTracksState.value) {
        if (player == null) return@LaunchedEffect
        // Resolve the exact override once the chosen track's group is in the
        // player's current tracks; before that, language preference applies.
        val embedded = selectedEmbeddedTextTrack
        val override = embedded?.let { chosen ->
            player.currentTracks.groups.getOrNull(chosen.groupIndex)
                ?.takeIf { it.type == C.TRACK_TYPE_TEXT && chosen.trackIndex in 0 until it.length }
                ?.let { TrackSelectionOverride(it.mediaTrackGroup, chosen.trackIndex) }
        }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
            applySubtitleSelection(
                hasSidecarSubtitles = source?.subtitles?.isNotEmpty() == true,
                selectedSubtitle = selectedSubtitle,
                selectedEmbedded = embedded,
                embeddedOverride = override,
            )
        }.build()
    }

    LaunchedEffect(player, selectedAudioTrack, audioTracksState.value) {
        if (player == null) return@LaunchedEffect
        val chosen = selectedAudioTrack
        val override = chosen?.let { picked ->
            player.currentTracks.groups.getOrNull(picked.groupIndex)
                ?.takeIf { it.type == C.TRACK_TYPE_AUDIO && picked.trackIndex in 0 until it.length }
                ?.let { TrackSelectionOverride(it.mediaTrackGroup, picked.trackIndex) }
        }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
            applyAudioSelection(chosen, override)
        }.build()
    }

    LaunchedEffect(player, maxHeight) {
        if (player == null) return@LaunchedEffect
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
            if (maxHeight == null) {
                clearVideoSizeConstraints()
            } else {
                setMaxVideoSize(RESOLUTION_MAX_WIDTH, maxHeight)
            }
        }.build()
    }

    LaunchedEffect(player) {
        val active = player ?: return@LaunchedEffect
        while (true) {
            if (!draggingState.value) {
                positionState.longValue = active.currentPosition.coerceAtLeast(0L)
                bufferedState.longValue = active.bufferedPosition.coerceAtLeast(0L)
                durationState.longValue = active.duration.coerceAtLeast(0L)
            }
            delay(POSITION_POLL_MS)
        }
    }

    return WatchPlayerState(
        player = player,
        positionState = positionState,
        bufferedState = bufferedState,
        durationState = durationState,
        playingState = playingState,
        bufferingState = bufferingState,
        draggingState = draggingState,
        cuesState = cuesState,
        heightsState = heightsState,
        errorState = errorState,
        textTracksState = textTracksState,
        failureState = failureState,
        audioTracksState = audioTracksState,
    )
}
