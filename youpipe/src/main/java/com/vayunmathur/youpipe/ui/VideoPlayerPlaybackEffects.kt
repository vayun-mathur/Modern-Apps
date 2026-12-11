package com.vayunmathur.youpipe.ui

import android.app.PictureInPictureParams
import android.graphics.Rect
import android.content.ComponentName
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.data.HistoryVideo
import com.vayunmathur.youpipe.ui.findActivity
import com.vayunmathur.youpipe.platform.CastPlayback
import com.vayunmathur.youpipe.platform.PlaybackService
import com.vayunmathur.youpipe.domain.AiSegment
import com.vayunmathur.youpipe.domain.SegmentAction
import com.vayunmathur.youpipe.domain.SponsorSegmentDetector
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import kotlinx.coroutines.delay

/**
 * Controller, transport, history, media-item, subtitle and tempo effects for
 * [rememberVideoPlayerPlaybackState].
 *
 * Moved from VideoPlayerPlaybackState.kt (FileLength split); behavior identical, effect keys
 * unchanged. State objects (not snapshots) are passed in so dispose blocks still read the
 * latest values.
 */
@Composable
internal fun VideoPlayerControllerLifecycle(
    controllerState: MutableState<MediaController?>,
    wasInPipModeState: MutableState<Boolean>,
) {
    val context = LocalContext.current
    var controller by controllerState
    val wasInPipMode by wasInPipModeState
    DisposableEffect(Unit) {
        val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()

        controllerFuture.addListener({
            // The future may already be cancelled by onDispose's releaseFuture (controller
            // churn during navigation); a bare get() then throws and surfaces as an
            // AbstractFuture RuntimeException. Swallow cancellation, keep real failures loud.
            controller = try {
                controllerFuture.get()
            } catch (_: java.util.concurrent.CancellationException) {
                null
            } catch (e: java.util.concurrent.ExecutionException) {
                Log.error("YouPipePlayer", "MediaController connect failed", e)
                null
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.error("YouPipePlayer", "MediaController connect interrupted", e)
                null
            }
        }, MoreExecutors.directExecutor())

        onDispose {
            // If we were ever in PiP (including PiP closed -> background audio), don't stop the
            // ExoPlayer inside the service. Just release the controller connection. The service
            // will itself switch to audio-only when PiP is dismissed to save bandwidth.
            val activity = runCatching { context.findActivity() }.getOrNull()
            val keepPlaying = wasInPipMode || activity?.isInPictureInPictureMode == true
            if (keepPlaying) {
                controller?.let {
                    // Disable video track to stop streaming video (audio-only background)
                    try {
                        it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                            .build()
                    } catch (e: IllegalStateException) {
                        Log.dev("YouPipePlayer", "Failed to disable video track on dispose", e)
                    }
                    it.release()
                }
            } else {
                controller?.let {
                    it.stop()
                    it.release()
                }
            }
            MediaController.releaseFuture(controllerFuture)
        }
    }
}

/** Observes the controller into the shared transport, aspect ratio and cues. */
@Composable
internal fun VideoPlayerTransportObserver(
    controller: MediaController?,
    aspectRatioState: MutableFloatState,
    cuesState: MutableState<List<Cue>>,
) {
    val context = LocalContext.current
    var aspectRatio by aspectRatioState
    var cues by cuesState
    // #565: a mid-playback SABR failure used to surface as a silent stall (the spinner spins,
    // nothing says why). Surface ExoPlayer errors as a message so the user knows playback died.
    val playbackErrorMessage = stringResource(R.string.playback_error)
    DisposableEffect(controller) {
        val player = controller ?: return@DisposableEffect onDispose {}
        // Sync initial playing state once controller is available
        CastPlayback.update { it.copy(playing = player.isPlaying) }
        // What a remote command is applied to, so the TV drives the same transport these buttons do.
        CastPlayback.attachPlayer(player)
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_TIMELINE_CHANGED) || events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    CastPlayback.update {
                        it.copy(
                            durationMs = player.duration.coerceAtLeast(0L),
                            buffering = player.playbackState == Player.STATE_BUFFERING,
                            playing = player.isPlaying,
                        )
                    }
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.error("YouPipePlayer", "Playback error", error)
                AppMessages.show(playbackErrorMessage)
            }
            override fun onIsPlayingChanged(isPlayingNow: Boolean) {
                CastPlayback.update { it.copy(playing = isPlayingNow) }
                val activity = runCatching { context.findActivity() }.getOrNull() ?: return
                val sourceRect = Rect()
                activity.window.decorView.getGlobalVisibleRect(sourceRect)
                activity.setPictureInPictureParams(PictureInPictureParams.Builder().apply {
                    setAutoEnterEnabled(isPlayingNow)
                    if (!sourceRect.isEmpty) setSourceRectHint(sourceRect)
                }.build())
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                val computed = videoSize.width.toFloat() / videoSize.height.toFloat() * videoSize.pixelWidthHeightRatio
                if (computed.isFinite() && computed > 0f) {
                    aspectRatio = computed
                }
            }
            override fun onCues(cueGroup: CueGroup) {
                Log.dev("YouPipeSubs", "onCues called with ${cueGroup.cues.size} cues")
                cues = cueGroup.cues
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            CastPlayback.detachPlayer(player)
            val activity = runCatching { context.findActivity() }.getOrNull() ?: return@onDispose
            val sourceRect = Rect()
            activity.window.decorView.getGlobalVisibleRect(sourceRect)
            activity.setPictureInPictureParams(PictureInPictureParams.Builder().apply {
                setAutoEnterEnabled(false)
                if (!sourceRect.isEmpty) setSourceRectHint(sourceRect)
            }.build())
        }
    }
}

/** Converts ExoPlayer's millisecond duration to [VideoInfo]'s seconds unit, falling back when unknown. */
internal fun historyDurationSeconds(playerDurationMs: Long, fallbackDurationSec: Long): Long =
    if (playerDurationMs > 0L) playerDurationMs / 1000L else fallbackDurationSec.coerceAtLeast(0L)

/** The 300 ms poll loop: transport position, sponsor-block skips and periodic history writes. */
@Composable
internal fun VideoPlayerPositionLoop(
    ypvm: YouPipeViewModel, videoInfo: VideoInfo, controller: MediaController?,
    isDragging: Boolean, sponsorBlockEnabled: Boolean, sponsorSegments: List<AiSegment>,
    segmentActions: Map<String, SegmentAction>,
    historyPositionState: MutableLongState, historyDurationState: MutableLongState,
) {
    var historyPosition by historyPositionState
    var historyDuration by historyDurationState
    val latestVideoInfo by rememberUpdatedState(videoInfo)
    val latestSponsorEnabled by rememberUpdatedState(sponsorBlockEnabled)
    val latestSponsorSegments by rememberUpdatedState(sponsorSegments)
    val latestSegmentActions by rememberUpdatedState(segmentActions)
    val skippedMessage = stringResource(R.string.ai_skipped_segment)
    val segmentMessage = stringResource(R.string.ai_segment_notice)
    LaunchedEffect(controller, isDragging) {
        val player = controller ?: return@LaunchedEffect
        var lastHistoryUpsert = 0L
        var lastNotifiedStart = -1L
        while (true) {
            if (!isDragging) {
                var position = player.currentPosition.coerceAtLeast(0L)
                if (latestSponsorEnabled) {
                    val hit = SponsorSegmentDetector.actionAt(position, latestSponsorSegments, latestSegmentActions)
                    if (hit != null && hit.second == SegmentAction.SKIP) {
                        player.seekTo(hit.first.end)
                        position = hit.first.end
                        AppMessages.show(skippedMessage)
                    } else if (hit != null && hit.second == SegmentAction.NOTIFY && hit.first.startMs != lastNotifiedStart) {
                        lastNotifiedStart = hit.first.startMs
                        AppMessages.show(segmentMessage)
                    }
                }

                CastPlayback.update {
                    it.copy(positionMs = position, bufferedMs = player.bufferedPosition.coerceAtLeast(0L))
                }
                historyPosition = position
                historyDuration = historyDurationSeconds(player.duration, latestVideoInfo.duration)
                if (player.isPlaying) {
                    val now = System.currentTimeMillis()
                    if (now - lastHistoryUpsert >= HISTORY_UPSERT_INTERVAL_MS) {
                        ypvm.upsertHistoryVideo(HistoryVideo.fromVideoData(latestVideoInfo.copy(duration = historyDuration), position))
                        lastHistoryUpsert = now
                    }
                }
            }
            delay(300)
        }
    }
}

/** Persists the final watch position once when leaving the player. */
@Composable
internal fun VideoPlayerHistoryPersist(
    ypvm: YouPipeViewModel,
    videoInfo: VideoInfo,
    historyPositionState: MutableLongState,
    historyDurationState: MutableLongState,
) {
    val latestVideoInfo by rememberUpdatedState(videoInfo)
    DisposableEffect(videoInfo.videoID) {
        onDispose {
            val durationSec = historyDurationState.longValue.takeIf { it > 0L } ?: latestVideoInfo.duration
            ypvm.upsertHistoryVideo(
                HistoryVideo.fromVideoData(
                    latestVideoInfo.copy(duration = durationSec),
                    historyPositionState.longValue,
                ),
            )
        }
    }
}


/** Applies the selected subtitle track to the controller. */
@Composable
internal fun VideoPlayerSubtitleEffect(
    controller: MediaController?,
    selectedSubtitle: SubtitleTrack?,
) {
    LaunchedEffect(controller, selectedSubtitle) {
        val player = controller ?: return@LaunchedEffect
        Log.dev("YouPipeSubs", "Selected subtitle changed: ${selectedSubtitle?.languageTag} url=${selectedSubtitle?.url}")
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
            val sub = selectedSubtitle
            if (sub == null) {
                setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            } else {
                setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                setPreferredTextLanguage(sub.languageTag)
                setPreferredTextRoleFlags(
                    if (sub.autoGenerated) C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND else C.ROLE_FLAG_CAPTION
                )
            }
        }.build()
    }
}

/** Applies tempo/pitch whenever they change (or the controller connects). */
@Composable
internal fun VideoPlayerTempoEffect(
    controller: MediaController?,
    playbackSpeed: Float,
    playbackPitch: Float,
) {
    LaunchedEffect(controller, playbackSpeed, playbackPitch) {
        controller?.playbackParameters = PlaybackParameters(playbackSpeed, playbackPitch)
    }
}
