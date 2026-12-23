package com.vayunmathur.youpipe.ui

import android.content.ComponentName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.platform.CastPlayback
import com.vayunmathur.youpipe.platform.PlaybackService
import com.vayunmathur.youpipe.platform.YouPipeViewModel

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
    val current = backStack.last()
    val visible = active != null && current !is Route.VideoPage && current !is Route.Loading
    val info = active?.takeIf { visible } ?: return

    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    val transport by CastPlayback.transport.collectAsState()
    var isPlaying by remember(info.videoId) { mutableStateOf(transport.playing) }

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
        title = info.title,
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
            ypvm.setActivePlayback(null)
        },
        modifier = modifier,
    )
}
