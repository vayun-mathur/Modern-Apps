package com.vayunmathur.youpipe.ui

import android.content.ComponentName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.domain.ClickbaitResult
import com.vayunmathur.youpipe.platform.ActiveBackgroundPlayback
import com.vayunmathur.youpipe.platform.CastPlayback
import com.vayunmathur.youpipe.platform.PlaybackService
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.platform.clearActivePlayback

/**
 * Resolves the docked mini-player title so it matches [VideoPage] and feeds: prefers the
 * on-device honest title when clickbait rewriting is enabled and the user has not toggled
 * "Show original title", falling back to [ActiveBackgroundPlayback.title] otherwise.
 */
internal fun resolveMiniPlayerTitle(
    playback: ActiveBackgroundPlayback,
    clickbaitEnabled: Boolean,
    clickbaitResult: ClickbaitResult?,
): String {
    val honestTitle = clickbaitResult?.honestTitle?.takeIf { it.isNotBlank() }
    return if (clickbaitEnabled && honestTitle != null && !playback.showOriginalTitle) {
        honestTitle
    } else {
        playback.title
    }
}

/**
 * Binds [YouPipeNowPlayingBar] to [PlaybackService] whenever a video is loaded in
 * the background and the user is outside [Route.VideoPage]. Renders nothing when
 * idle or while the full video screen is visible.
 */
@Composable
fun YouPipePlayingBottomBar(
    ypvm: YouPipeViewModel,
    backStack: NavBackStack<Route>,
    modifier: Modifier = Modifier,
) {
    val active by ypvm.activePlayback.collectAsState()
    val visible = shouldShowYouPipeMiniPlayer(backStack, active != null)
    val info = active?.takeIf { visible } ?: return

    val clickbaitEnabled by ypvm.clickbaitEnabled.collectAsState()
    val clickbaitCache by ypvm.clickbaitCache.collectAsState()
    val videoState by ypvm.videoState.collectAsState()
    val displayTitle = resolveMiniPlayerTitle(
        playback = info,
        clickbaitEnabled = clickbaitEnabled,
        clickbaitResult = videoState.takeIf { it.videoId == info.videoId }?.clickbait
            ?: clickbaitCache[info.videoId],
    )

    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    val transport by CastPlayback.transport.collectAsState()
    val castState by CastPlayback.state.collectAsState()
    val isCasting = castState is CastPlayback.State.Casting
    var isPlaying by remember(info.videoId) { mutableStateOf(transport.playing) }
    var videoAspectRatio by remember(info.videoId) { mutableFloatStateOf(16f / 9f) }

    DisposableEffect(info.videoId) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        var attachedListener: Player.Listener? = null
        future.addListener({
            val player = try {
                future.get()
            } catch (_: java.util.concurrent.CancellationException) {
                null
            } catch (e: java.util.concurrent.ExecutionException) {
                Log.error("YouPipeMiniPlayer", "MediaController connect failed", e)
                null
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
            if (player != null) {
                controller = player
                isPlaying = player.isPlaying
                if (player.playbackState == Player.STATE_IDLE && player.currentMediaItem == null) {
                    ypvm.setActivePlayback(null)
                    return@addListener
                }
                // Keep video decoding active for the live mini-player thumbnail while in foreground.
                try {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                        .build()
                } catch (e: IllegalStateException) {
                    Log.dev("YouPipeMiniPlayer", "Failed to enable video track for mini-player", e)
                }
                val initialSize = player.videoSize
                if (initialSize.width > 0 && initialSize.height > 0) {
                    val ratio = initialSize.width.toFloat() / initialSize.height.toFloat() * initialSize.pixelWidthHeightRatio
                    if (ratio.isFinite() && ratio > 0f) videoAspectRatio = ratio
                }
                val listener = object : Player.Listener {
                    override fun onIsPlayingChanged(playingNow: Boolean) {
                        isPlaying = playingNow
                        CastPlayback.update { it.copy(playing = playingNow) }
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_IDLE && player.currentMediaItem == null) {
                            ypvm.setActivePlayback(null)
                        }
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width <= 0 || videoSize.height <= 0) return
                        val ratio = videoSize.width.toFloat() / videoSize.height.toFloat() * videoSize.pixelWidthHeightRatio
                        if (ratio.isFinite() && ratio > 0f) videoAspectRatio = ratio
                    }
                }
                attachedListener = listener
                player.addListener(listener)
            }
        }, MoreExecutors.directExecutor())

        onDispose {
            val player = controller
            attachedListener?.let { player?.removeListener(it) }
            player?.release()
            controller = null
            MediaController.releaseFuture(future)
        }
    }

    YouPipeNowPlayingBar(
        title = displayTitle,
        author = info.author,
        thumbnailUrl = info.thumbnailUrl,
        isPlaying = isPlaying,
        onOpen = {
            if (backStack.last() != Route.VideoPage(info.videoId)) {
                backStack.add(Route.VideoPage(info.videoId))
            }
        },
        onTogglePlayPause = {
            val player = controller
            if (player != null) {
                if (player.isPlaying) player.pause() else player.play()
            }
        },
        onClose = {
            controller?.let { player ->
                player.stop()
                player.clearMediaItems()
            }
            CastPlayback.update { it.copy(playing = false) }
            ypvm.clearActivePlayback()
        },
        modifier = modifier,
        player = controller?.takeUnless { isCasting },
        videoAspectRatio = videoAspectRatio,
    )
}

/**
 * True when the docked mini-player should render: playback is active and the active non-dialog
 * destination is neither [Route.VideoPage] (even beneath a dialog) nor [Route.Loading].
 */
internal fun shouldShowYouPipeMiniPlayer(
    backStack: NavBackStack<Route>,
    hasActivePlayback: Boolean,
): Boolean {
    if (!hasActivePlayback) return false
    val activePage = activePageRoute(backStack)
    return activePage !is Route.VideoPage && activePage !is Route.Loading
}
