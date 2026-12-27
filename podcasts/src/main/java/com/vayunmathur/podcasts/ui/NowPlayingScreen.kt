package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconBedtime
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFastForward
import com.vayunmathur.library.ui.IconFastRewind
import com.vayunmathur.library.ui.IconFormatListNumbered
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconTune
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.domain.SleepTimerMode
import com.vayunmathur.podcasts.platform.NowPlayingState
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.ui.components.PodcastArtwork

/** Navigation callbacks for [NowPlayingScreen]. */
data class NowPlayingNav(
    val onOpenSpeed: () -> Unit,
    val onOpenSleepTimer: () -> Unit,
    val onOpenChapters: (mediaId: String, isAudiobook: Boolean) -> Unit,
    val onOpenBookmarks: (mediaId: String, isAudiobook: Boolean) -> Unit,
    val onOpenQueue: () -> Unit,
    val onBack: () -> Unit,
)

/** Full Now Playing screen with scrubber, skip 15s/30s, pitch-corrected speed, sleep timer, chapters, and bookmarks. */
@Composable
fun NowPlayingScreen(
    state: NowPlayingState,
    onAction: (PodcastAction) -> Unit,
    nav: NowPlayingNav,
) {
    DetailScaffold(
        title = stringResource(R.string.now_playing_title),
        onNavigateBack = nav.onBack,
    ) {
        val item = state.item
        if (item == null) {
            EmptyState(title = stringResource(R.string.now_playing_empty), icon = { IconMic() })
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                PodcastArtwork(
                    artworkUri = item.artworkUri,
                    size = 240.dp,
                    cornerRadius = 20.dp,
                    isAudiobook = item.isAudiobook,
                )
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                state.activeChapter?.let { ch ->
                    Text(
                        text = ch.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.sleepTimer.isActive) {
                    val timerText =
                        when (state.sleepTimer.mode) {
                            SleepTimerMode.EndOfEpisode -> stringResource(R.string.sleep_timer_end_of_episode)
                            else ->
                                stringResource(
                                    R.string.sleep_timer_remaining,
                                    PlaybackDomain.formatDuration(state.sleepTimer.remainingMs),
                                )
                        }
                    Text(
                        text = timerText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                PlayerSeekBar(state = state, onAction = onAction)
                PlayerMainTransport(state = state, onAction = onAction)
                PlayerUtilityRow(
                    state = state,
                    mediaId = item.id,
                    isAudiobook = item.isAudiobook,
                    nav = nav,
                )
            }
        }
    }
}

@Composable
private fun PlayerSeekBar(
    state: NowPlayingState,
    onAction: (PodcastAction) -> Unit,
) {
    val seekLabel = stringResource(R.string.a11y_seek_bar)
    val fraction =
        if (state.durationMs > 0L) {
            (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = fraction,
            onValueChange = { f ->
                if (state.durationMs > 0L) onAction(PodcastAction.SeekTo((f * state.durationMs).toLong()))
            },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekLabel },
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = PlaybackDomain.formatDuration(state.positionMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = PlaybackDomain.formatDuration(state.durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PlayerMainTransport(
    state: NowPlayingState,
    onAction: (PodcastAction) -> Unit,
) {
    val skipBackDesc = stringResource(R.string.a11y_skip_back, state.skipBackSeconds)
    val skipFwdDesc = stringResource(R.string.a11y_skip_forward, state.skipForwardSeconds)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { onAction(PodcastAction.SkipBack) },
            modifier = Modifier.semantics { contentDescription = skipBackDesc },
        ) {
            IconFastRewind(Modifier.size(36.dp))
        }
        Spacer(Modifier.width(24.dp))
        Box(
            modifier =
                Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable(role = Role.Button) { onAction(PodcastAction.TogglePlayPause) },
            contentAlignment = Alignment.Center,
        ) {
            val tint = MaterialTheme.colorScheme.onPrimaryContainer
            if (state.isPlaying) IconPause(tint = tint) else IconPlay(tint = tint)
        }
        Spacer(Modifier.width(24.dp))
        IconButton(
            onClick = { onAction(PodcastAction.SkipForward) },
            modifier = Modifier.semantics { contentDescription = skipFwdDesc },
        ) {
            IconFastForward(Modifier.size(36.dp))
        }
    }
}

@Composable
private fun PlayerUtilityRow(
    state: NowPlayingState,
    mediaId: String,
    isAudiobook: Boolean,
    nav: NowPlayingNav,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UtilityAction(
            icon = { IconTune() },
            label = PlaybackDomain.formatSpeed(state.playbackSpeed),
            onClick = nav.onOpenSpeed,
        )
        UtilityAction(
            icon = { IconBedtime() },
            label = stringResource(R.string.player_sleep),
            onClick = nav.onOpenSleepTimer,
        )
        UtilityAction(
            icon = { IconFormatListNumbered() },
            label = stringResource(R.string.player_chapters),
            onClick = { nav.onOpenChapters(mediaId, isAudiobook) },
        )
        UtilityAction(
            icon = { IconBookmark() },
            label = stringResource(R.string.player_bookmarks),
            onClick = { nav.onOpenBookmarks(mediaId, isAudiobook) },
        )
        UtilityAction(
            icon = { IconList() },
            label = stringResource(R.string.player_queue),
            onClick = nav.onOpenQueue,
        )
    }
}

@Composable
private fun UtilityAction(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
