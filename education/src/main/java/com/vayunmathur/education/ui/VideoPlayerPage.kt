package com.vayunmathur.education.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.material3.buttons.PlayPauseButton
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.delay
import java.util.Locale

private const val VIDEO_TAG = "VideoPlayerPage"
private val VIDEO_MAX_WIDTH = 960.dp

internal fun isAllowedVideoUrl(videoUrl: String): Boolean {
    val scheme = runCatching { Uri.parse(videoUrl).scheme?.lowercase(Locale.ROOT) }.getOrNull()
    return scheme == "https" || scheme == "http"
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoPlayerPage(
    backStack: NavBackStack<Route>,
    videoUrl: String,
    title: String,
) {
    val urlValid = remember(videoUrl) { isAllowedVideoUrl(videoUrl) }
    var failed by remember(videoUrl) { mutableStateOf(!urlValid) }
    var retryCount by remember(videoUrl) { mutableIntStateOf(0) }
    var savedPositionMs by rememberSaveable(videoUrl) { mutableLongStateOf(0L) }

    if (failed || !urlValid) {
        VideoPlayerContent(
            title = title,
            failed = true,
            buffering = false,
            positionMs = 0L,
            durationMs = 0L,
            onNavigateBack = { backStack.pop() },
            onRetry = {
                if (urlValid) {
                    failed = false
                    retryCount++
                }
            },
            onSeek = {},
            onSeekFinished = {},
            surface = {},
        )
    } else {
        VideoSurface(
            title = title,
            videoUrl = videoUrl,
            retryCount = retryCount,
            initialPositionMs = savedPositionMs,
            onNavigateBack = { backStack.pop() },
            onPositionChange = { savedPositionMs = it },
            onError = { failed = true },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoSurface(
    title: String,
    videoUrl: String,
    retryCount: Int,
    initialPositionMs: Long,
    onNavigateBack: () -> Unit,
    onPositionChange: (Long) -> Unit,
    onError: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // Keyed by retryCount as well as the URL: the DisposableEffect below is
    // keyed by both and releases the player when its keys change, so a retry
    // must build a fresh player — reusing the released one throws.
    val player = remember(videoUrl, retryCount) { ExoPlayer.Builder(context).build() }
    var buffering by remember(videoUrl, retryCount) { mutableStateOf(true) }

    DisposableEffect(videoUrl, retryCount, lifecycleOwner) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) buffering = false
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.error(VIDEO_TAG, "Video playback failed (${error.errorCodeName})", error)
                    onError()
                }
            }
        val lifecycleObserver =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    player.pause()
                }
            }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        val factory = ProgressiveMediaSource.Factory(DefaultHttpDataSource.Factory())
        player.setMediaSource(factory.createMediaSource(MediaItem.fromUri(videoUrl)))
        if (initialPositionMs > 0L) {
            player.seekTo(initialPositionMs)
        }
        player.prepare()
        player.playWhenReady = true
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            player.release()
        }
    }

    var position by remember(player) { mutableLongStateOf(initialPositionMs) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var dragging by remember(player) { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (true) {
            if (!dragging) {
                position = player.currentPosition.coerceAtLeast(0L)
                duration = player.duration.coerceAtLeast(0L)
                onPositionChange(position)
            }
            delay(300)
        }
    }

    VideoPlayerContent(
        title = title,
        failed = false,
        buffering = buffering,
        positionMs = position,
        durationMs = duration,
        onNavigateBack = onNavigateBack,
        onRetry = {},
        onSeek = {
            dragging = true
            position = it
        },
        onSeekFinished = {
            player.seekTo(position)
            onPositionChange(position)
            dragging = false
        },
        surface = {
            PlayerSurface(
                player = player,
                modifier = Modifier.fillMaxSize(),
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            )
            if (!buffering) {
                PlayPauseButton(
                    player = player,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        },
    )
}

/** Stateless video player chrome: error state, loading label, and seek bar over a caller-provided surface. */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoPlayerContent(
    title: String,
    failed: Boolean,
    buffering: Boolean,
    positionMs: Long,
    durationMs: Long,
    onNavigateBack: () -> Unit,
    onRetry: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    surface: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val seekBarDesc = stringResource(R.string.video_seek_bar)
    AppScaffold(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        onNavigateBack = onNavigateBack,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = VIDEO_MAX_WIDTH,
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (failed) {
                    VideoError(onRetry = onRetry)
                } else {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .weight(1f, fill = false)
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f),
                        ) {
                            surface()
                            if (buffering) {
                                Text(
                                    stringResource(R.string.loading),
                                    modifier =
                                        Modifier
                                            .align(Alignment.Center)
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                DateUtils.formatElapsedTime(positionMs / 1000),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            val maxPos = durationMs.toFloat().coerceAtLeast(1f)
                            Slider(
                                value = positionMs.toFloat().coerceIn(0f, maxPos),
                                onValueChange = { onSeek(it.toLong()) },
                                onValueChangeFinished = onSeekFinished,
                                enabled = durationMs > 0L,
                                valueRange = 0f..maxPos,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .padding(horizontal = 8.dp)
                                        .semantics { contentDescription = seekBarDesc },
                            )
                            Text(
                                DateUtils.formatElapsedTime(durationMs / 1000),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoError(onRetry: () -> Unit) {
    Column(
        Modifier
            .padding(24.dp)
            .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.couldn_t_load_this_video),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.check_your_connection_and_try_again),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}
