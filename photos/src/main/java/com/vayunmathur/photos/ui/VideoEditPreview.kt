package com.vayunmathur.photos.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.platform.VideoEditViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@OptIn(UnstableApi::class)
@Composable
internal fun VideoEditPreview(
    vm: VideoEditViewModel,
    state: VideoEditState,
    uri: android.net.Uri,
    showCropOverlay: Boolean,
    showCenterPlayButton: Boolean = true,
    playToggleToken: Int = 0,
    onPlayingChanged: (Boolean) -> Unit = {},
    onPositionMsChanged: (Long) -> Unit = {},
    onVideoAspectChanged: (Float) -> Unit = {},
) {
    val context = LocalContext.current
    var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }
    var isPlaying by remember { mutableStateOf(true) }
    val currentOnPlayingChanged by rememberUpdatedState(onPlayingChanged)
    val currentOnPositionChanged by rememberUpdatedState(onPositionMsChanged)
    val currentOnAspectChanged by rememberUpdatedState(onVideoAspectChanged)

    val exoPlayer = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = true
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }

    LaunchedEffect(playToggleToken) {
        if (playToggleToken > 0) {
            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
        }
    }

    // Report duration and live playback position up to the caller.
    LaunchedEffect(exoPlayer, state.trimStartMs) {
        var durationReported = false
        while (isActive) {
            if (!durationReported) {
                val d = exoPlayer.duration
                if (d > 0) {
                    vm.setDuration(d)
                    durationReported = true
                }
            }
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            currentOnPositionChanged(state.trimStartMs + pos)
            delay(150)
        }
    }

    // Live crop/rotate/filter effects; show uncropped frame while actively dragging crop handles.
    LaunchedEffect(
        state.rotationDegrees, state.flipHorizontal,
        state.cropLeft, state.cropTop, state.cropRight, state.cropBottom,
        state.brightness, state.contrast, state.saturation, state.filterPreset,
        showCropOverlay,
    ) {
        val effectState = if (showCropOverlay) {
            state.copy(cropLeft = null, cropTop = null, cropRight = null, cropBottom = null)
        } else {
            state
        }
        exoPlayer.setVideoEffects(vm.buildVideoEffects(effectState))
    }

    // Trim preview: re-clip the source when the committed range changes.
    LaunchedEffect(state.trimStartMs, state.trimEndMs, state.durationMs) {
        if (state.durationMs <= 0L) return@LaunchedEffect
        val startMs = state.trimStartMs.coerceIn(0L, state.durationMs)
        val rawEnd = if (state.trimEndMs > 0L) state.trimEndMs else state.durationMs
        val endMs = rawEnd.coerceIn(startMs, state.durationMs)
        val item = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
            .build()
        val wasPlaying = exoPlayer.playWhenReady
        exoPlayer.setMediaItem(item)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = wasPlaying
    }

    // Mute and playback speed.
    LaunchedEffect(state.muted) {
        exoPlayer.volume = if (state.muted) 0f else 1f
    }
    LaunchedEffect(state.playbackSpeed) {
        exoPlayer.setPlaybackSpeed(state.playbackSpeed)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                currentOnPlayingChanged(playing)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
                    if (ratio.isFinite() && ratio > 0f) {
                        videoAspectRatio = ratio
                        currentOnAspectChanged(ratio)
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    val displayAspect = if (state.rotationDegrees % 180 != 0) 1f / videoAspectRatio else videoAspectRatio
    BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val maxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val containerRatio = maxW / maxH
        val (vpW, vpH) = if (displayAspect > containerRatio) {
            maxW to (maxW / displayAspect)
        } else {
            (maxH * displayAspect) to maxH
        }
        val density = LocalDensity.current
        Box(
            modifier = Modifier.size(with(density) { vpW.toDp() }, with(density) { vpH.toDp() }),
            contentAlignment = Alignment.Center,
        ) {
            PlayerSurface(
                player = exoPlayer,
                modifier = Modifier.fillMaxSize(),
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            )
            if (showCropOverlay) {
                CropOverlay(
                    state = state,
                    onCrop = { r ->
                        if (r.left <= 0.001f && r.top <= 0.001f && r.right >= 0.999f && r.bottom >= 0.999f) {
                            vm.clearCrop()
                        } else {
                            vm.setCrop(r.left, r.top, r.right, r.bottom)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (showCenterPlayButton) {
            IconButton(onClick = { if (isPlaying) exoPlayer.pause() else exoPlayer.play() }) {
                if (isPlaying) {
                    IconPause(modifier = Modifier.size(56.dp), tint = Color.White.copy(alpha = 0.85f))
                } else {
                    IconPlayCircle(modifier = Modifier.size(56.dp), tint = Color.White.copy(alpha = 0.85f))
                }
            }
        }
    }
}
