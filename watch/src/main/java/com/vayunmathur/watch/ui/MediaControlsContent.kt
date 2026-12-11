package com.vayunmathur.watch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.watch.R

/** Pure rendering of the phone media-bridge state (screenshot fixture surface). */
@Composable
fun MediaControlsContent(
    state: MediaControlsState,
    onGrantListener: () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
) {
    AppScaffold(
        title = stringResource(R.string.media_controls),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                if (!state.listenerGranted) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(Spacing.lg),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            Text(
                                text = stringResource(R.string.media_listener_needed),
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(onClick = onGrantListener) {
                                Text(
                                    text = stringResource(R.string.grant_listener),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (state.sessions.isEmpty()) {
                    Text(
                        text = stringResource(R.string.media_nothing_playing),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.sessions.forEach { session ->
                        val hasTitle = session.title.isNotBlank()
                        val primaryTitle = if (hasTitle) session.title else session.appLabel
                        val statusLabel =
                            stringResource(
                                if (session.isPlaying) R.string.media_playing else R.string.media_paused,
                            )
                        val metaText =
                            if (hasTitle && session.appLabel.isNotBlank()) {
                                stringResource(R.string.media_session_meta, session.appLabel, statusLabel)
                            } else {
                                statusLabel
                            }
                        Card(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {},
                        ) {
                            Column(
                                modifier = Modifier.padding(Spacing.lg),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                Text(
                                    text = primaryTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (session.artist.isNotBlank()) {
                                    Text(
                                        text = session.artist,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = metaText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color =
                                        if (session.isPlaying) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (state.maxVolume > 0) {
                    Text(
                        text = stringResource(R.string.media_volume, state.volume, state.maxVolume),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
