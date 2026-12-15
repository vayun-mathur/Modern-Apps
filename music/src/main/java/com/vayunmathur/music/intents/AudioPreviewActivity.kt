package com.vayunmathur.music.intents

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.music.R
import com.vayunmathur.music.platform.formatDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Lightweight popup player for a single audio file, mirroring AOSP Music's `.AudioPreview`:
 * it handles `ACTION_VIEW` for a validated `file://` or `content://` audio URI and plays just
 * that one track in a small dialog over whatever app launched it — it does NOT open the full
 * Music app.
 *
 * Self-contained (its own ExoPlayer, no library/database dependency) so it stays fast and
 * works before the library has been scanned.
 */
private const val TAG = "AudioPreviewActivity"
private const val POSITION_POLL_MS = 250L

/** Popup preview activity for external `ACTION_VIEW` audio intents. */
class AudioPreviewActivity : ComponentActivity() {
    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = AudioPreviewUriValidator.validate(this, intent?.action, intent?.data)
        if (uri == null) {
            Log.status(TAG, "Rejected invalid audio preview intent")
            finish()
            return
        }

        // Mirror PlaybackService: request audio focus (second arg true) so
        // other apps duck/pause, and pause on audio-becoming-noisy
        // (headphones unplugged) instead of blasting through the speaker.
        val audioAttributes =
            AudioAttributes
                .Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()
        val exo =
            ExoPlayer
                .Builder(this)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .build()
                .apply {
                    setMediaItem(MediaItem.fromUri(uri))
                    prepare()
                    playWhenReady = true
                }
        player = exo

        val initialTitle = fallbackTitle(uri, getString(R.string.audio_preview_default_title))

        setContent {
            DynamicTheme {
                PreviewCard(exo, uri, initialTitle) { finish() }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }
}

private fun fallbackTitle(
    uri: Uri,
    defaultTitle: String,
): String = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: defaultTitle

/** Best-effort display title resolved off the main thread: metadata TITLE, else content DISPLAY_NAME, else fallback. */
private fun resolveTitleOffMain(
    context: Context,
    uri: Uri,
    fallback: String,
): String {
    val fromMetadata =
        runCatching {
            MediaMetadataRetriever().use { mmr ->
                mmr.setDataSource(context, uri)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.status(TAG, "Metadata title lookup failed", error)
        }.getOrNull()
    if (fromMetadata != null) return fromMetadata

    if (uri.scheme.equals("content", ignoreCase = true)) {
        val fromProvider =
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1 && c.moveToFirst()) {
                        c.getString(idx)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Log.status(TAG, "Content display name lookup failed", error)
            }.getOrNull()
        if (fromProvider != null) return fromProvider
    }
    return fallback
}

@Composable
private fun PreviewCard(
    player: ExoPlayer,
    uri: Uri,
    initialTitle: String,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val title by produceState(initialValue = initialTitle, uri) {
        value = withContext(Dispatchers.IO) { resolveTitleOffMain(context, uri, initialTitle) }
    }
    var isPlaying by remember { mutableStateOf(player.playWhenReady) }
    var duration by remember { mutableLongStateOf(0L) }
    var position by remember { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf(false) }
    var playbackFailed by remember { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onPlaybackStateChanged(state: Int) {
                    val d = player.duration
                    if (d > 0) duration = d
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.error(TAG, "Audio preview playback failed", error)
                    playbackFailed = true
                    isPlaying = false
                }
            }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // Poll position while not actively scrubbing.
    LaunchedEffect(Unit) {
        while (true) {
            if (!scrubbing) {
                position = player.currentPosition.coerceAtLeast(0L).toFloat()
                if (player.duration > 0) duration = player.duration
            }
            delay(POSITION_POLL_MS)
        }
    }

    AudioPreviewOverlay(
        title = title,
        isPlaying = isPlaying,
        duration = duration,
        position = position,
        playbackFailed = playbackFailed,
        onScrub = {
            scrubbing = true
            position = it
        },
        onScrubFinished = {
            player.seekTo(position.toLong())
            scrubbing = false
        },
        onTogglePlayPause = { togglePreviewPlayback(player) },
        onClose = onClose,
    )
}

@Composable
internal fun AudioPreviewOverlay(
    title: String,
    isPlaying: Boolean,
    duration: Long,
    position: Float,
    playbackFailed: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onClose: () -> Unit,
) {
    val inspectMode = LocalInspectionMode.current
    val dismissLabel = stringResource(R.string.a11y_dismiss)
    // Full-screen scrim; tapping outside the card dismisses (the activity window
    // is translucent, so the launching app shows through).
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = dismissLabel,
                ) { onClose() }
                .then(if (inspectMode) Modifier.semantics { contentDescription = dismissLabel } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        // Swallow taps on the card so they don't dismiss.
        Box(
            modifier =
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {},
        ) {
            Card(modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    PreviewHeaderRow(title = title, playbackFailed = playbackFailed, onClose = onClose)
                    PreviewSliderAndControls(
                        isPlaying = isPlaying,
                        duration = duration,
                        position = position,
                        onScrub = onScrub,
                        onScrubFinished = onScrubFinished,
                        onTogglePlayPause = onTogglePlayPause,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewHeaderRow(
    title: String,
    playbackFailed: Boolean,
    onClose: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconLibraryMusic()
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        IconButton(onClick = onClose) { IconClose() }
    }
    if (playbackFailed) {
        Text(
            text = stringResource(R.string.audio_preview_error),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier =
                Modifier
                    .padding(top = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun PreviewSliderAndControls(
    isPlaying: Boolean,
    duration: Long,
    position: Float,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onTogglePlayPause: () -> Unit,
) {
    val resources = LocalResources.current
    val seekBarDescription = stringResource(R.string.a11y_seek_bar)
    val total = duration.coerceAtLeast(0L)
    val totalFormatted = formatDuration(total)
    Slider(
        value = if (total > 0) position.coerceIn(0f, total.toFloat()) else 0f,
        onValueChange = onScrub,
        onValueChangeFinished = onScrubFinished,
        valueRange = 0f..(if (total > 0) total.toFloat() else 1f),
        valueFormatter = { current ->
            resources.getString(R.string.a11y_seek_position, formatDuration(current.toLong()), totalFormatted)
        },
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .semantics { contentDescription = seekBarDescription },
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(formatDuration(position.toLong()), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            IconButton(onClick = onTogglePlayPause) {
                if (isPlaying) IconPause() else IconPlay()
            }
        }
        Text(totalFormatted, style = MaterialTheme.typography.bodySmall)
    }
}

/** Toggles preview playback, restarting from 0 when the track already ended. */
internal fun togglePreviewPlayback(player: Player) {
    if (player.isPlaying) {
        player.pause()
    } else {
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
        } else if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
            player.prepare()
        }
        player.play()
    }
}
