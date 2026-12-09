package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvDialog
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvListRow
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.SubtitleTrack
import com.vayunmathur.uniflix.ui.AudioTrackOption
import com.vayunmathur.uniflix.ui.EmbeddedTextTrack

/**
 * A stream/source picker over the player: a focusable list of rows plus
 * Cancel. Pickers are dialogs on TV — no bottom sheets ten feet away.
 */
@Composable
fun TvPickerDialog(
    title: String,
    onDismiss: () -> Unit,
    rows: LazyListScope.(FocusRequester) -> Unit,
) {
    val rowFocus = remember { FocusRequester() }
    TvInitialFocus(rowFocus, key = title)
    TvDialog(
        title = title,
        onDismissRequest = onDismiss,
        content = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                rows(rowFocus)
            }
        },
        buttons = {
            TvButton(text = stringResource(UiR.string.cancel), onClick = onDismiss)
        },
    )
}

/** ABR-ladder label for a rendition height, mirroring the phone's labels. */
internal fun resolutionLabel(height: Int): String = when {
    height >= 2100 -> "4K"
    height >= 1000 -> "1080p"
    height >= 680 -> "720p"
    height >= 460 -> "480p"
    else -> "${height}p"
}

/** Server picker: one row per healthy server, the current one checked. */
@Composable
internal fun TvServerPickerDialog(
    servers: List<String>,
    selectedTitle: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    TvPickerDialog(
        title = stringResource(R.string.server),
        onDismiss = onDismiss,
        rows = { rowFocus ->
            val initialServer = servers.firstOrNull {
                it.equals(selectedTitle ?: "", ignoreCase = true)
            } ?: servers.firstOrNull()
            items(servers, key = { "server-$it" }) { server ->
                TvListRow(
                    headline = server,
                    selected = server.equals(selectedTitle ?: "", ignoreCase = true),
                    onClick = { onSelect(server) },
                    modifier = if (server == initialServer) {
                        Modifier.focusRequester(rowFocus)
                    } else {
                        Modifier
                    },
                )
            }
        },
    )
}

/**
 * Subtitle picker: an Off row plus one row per track. Sidecars win — embedded
 * manifest tracks are only offered when the source carries no sidecars.
 */
@Composable
internal fun TvSubtitlePickerDialog(
    subtitles: List<SubtitleTrack>,
    selected: SubtitleTrack?,
    onDismiss: () -> Unit,
    onSelect: (SubtitleTrack?) -> Unit,
    embeddedTextTracks: List<EmbeddedTextTrack> = emptyList(),
    selectedEmbedded: EmbeddedTextTrack? = null,
    onSelectEmbedded: (EmbeddedTextTrack?) -> Unit = {},
) {
    val showEmbedded = subtitles.isEmpty() && embeddedTextTracks.isNotEmpty()
    TvPickerDialog(
        title = stringResource(R.string.subtitles_cc),
        onDismiss = onDismiss,
        rows = { rowFocus ->
            items(listOf(Unit), key = { "sub-off" }) {
                TvListRow(
                    headline = stringResource(R.string.subtitles_off),
                    selected = selected == null && selectedEmbedded == null,
                    onClick = { onSelect(null); onSelectEmbedded(null) },
                    modifier = if (selected == null && selectedEmbedded == null) {
                        Modifier.focusRequester(rowFocus)
                    } else {
                        Modifier
                    },
                )
            }
            if (showEmbedded) {
                items(embeddedTextTracks, key = { "emb-${it.id}" }) { track ->
                    TvListRow(
                        headline = track.displayName,
                        selected = selectedEmbedded?.id == track.id,
                        onClick = { onSelectEmbedded(track) },
                        modifier = if (selectedEmbedded?.id == track.id) {
                            Modifier.focusRequester(rowFocus)
                        } else {
                            Modifier
                        },
                    )
                }
            } else {
                items(subtitles, key = { "sub-${it.url}" }) { sub ->
                    TvListRow(
                        headline = sub.displayName.ifBlank { sub.language },
                        selected = selected?.url == sub.url,
                        onClick = { onSelect(sub) },
                        modifier = if (selected?.url == sub.url) {
                            Modifier.focusRequester(rowFocus)
                        } else {
                            Modifier
                        },
                    )
                }
            }
        },
    )
}

/** Audio picker: Auto (player default) plus one row per audio track. */
@Composable
internal fun TvAudioPickerDialog(
    audioTracks: List<AudioTrackOption>,
    selected: AudioTrackOption?,
    onDismiss: () -> Unit,
    onSelect: (AudioTrackOption?) -> Unit,
) {
    TvPickerDialog(
        title = stringResource(R.string.audio),
        onDismiss = onDismiss,
        rows = { rowFocus ->
            items(listOf(Unit), key = { "audio-auto" }) {
                TvListRow(
                    headline = stringResource(R.string.auto),
                    selected = selected == null,
                    onClick = { onSelect(null) },
                    modifier = if (selected == null) {
                        Modifier.focusRequester(rowFocus)
                    } else {
                        Modifier
                    },
                )
            }
            items(audioTracks, key = { "audio-${it.id}" }) { track ->
                TvListRow(
                    headline = track.displayName,
                    selected = selected?.id == track.id,
                    onClick = { onSelect(track) },
                    modifier = if (selected?.id == track.id) {
                        Modifier.focusRequester(rowFocus)
                    } else {
                        Modifier
                    },
                )
            }
        },
    )
}

/** Quality picker: Auto plus one row per rendition height. */
@Composable
internal fun TvQualityPickerDialog(
    heights: List<Int>,
    selectedHeight: Int?,
    onDismiss: () -> Unit,
    onSelect: (Int?) -> Unit,
) {
    TvPickerDialog(
        title = stringResource(R.string.quality),
        onDismiss = onDismiss,
        rows = { rowFocus ->
            items(listOf(Unit), key = { "q-auto" }) {
                TvListRow(
                    headline = stringResource(R.string.auto),
                    selected = selectedHeight == null,
                    onClick = { onSelect(null) },
                    modifier = if (selectedHeight == null) {
                        Modifier.focusRequester(rowFocus)
                    } else {
                        Modifier
                    },
                )
            }
            items(heights, key = { "q-$it" }) { height ->
                TvListRow(
                    headline = resolutionLabel(height),
                    selected = selectedHeight == height,
                    onClick = { onSelect(height) },
                    modifier = if (selectedHeight == height) {
                        Modifier.focusRequester(rowFocus)
                    } else {
                        Modifier
                    },
                )
            }
        },
    )
}
