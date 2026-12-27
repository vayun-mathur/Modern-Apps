package com.vayunmathur.podcasts.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFastRewind
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.platform.NowPlayingState

/** Docked mini-player bar sitting above the bottom navigation bar; hidden when idle. */
@Composable
fun MiniPlayerBar(
    nowPlaying: NowPlayingState,
    onOpen: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val item = nowPlaying.item ?: return
    val openLabel = stringResource(R.string.a11y_open_now_playing)
    val skipBackLabel = stringResource(R.string.a11y_skip_back, nowPlaying.skipBackSeconds)
    val inspectMode = LocalInspectionMode.current
    val progress =
        if (nowPlaying.durationMs > 0L) {
            (nowPlaying.positionMs.toFloat() / nowPlaying.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClickLabel = openLabel, onClick = onOpen)
                .then(if (inspectMode) Modifier.semantics { contentDescription = openLabel } else Modifier),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PodcastArtwork(
                    artworkUri = item.artworkUri,
                    size = 44.dp,
                    cornerRadius = 8.dp,
                    isAudiobook = item.isAudiobook,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = onSkipBack,
                    modifier = Modifier.semantics { contentDescription = skipBackLabel },
                ) {
                    IconFastRewind()
                }
                IconButton(onClick = onTogglePlayPause) {
                    if (nowPlaying.isPlaying) IconPause() else IconPlay()
                }
            }
        }
    }
}
