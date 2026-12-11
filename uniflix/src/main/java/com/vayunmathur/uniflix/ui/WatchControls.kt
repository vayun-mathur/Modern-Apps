package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconLanguage
import com.vayunmathur.library.ui.IconVolumeUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.SubtitleTrack

internal const val SKIP_MS = 10_000L

private fun Modifier.chipModifier(): Modifier =
    background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(4.dp))

internal fun formatWatchTime(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

private fun resolutionLabel(height: Int): String = when {
    height >= 2100 -> "4K"
    height >= 1000 -> "1080p"
    height >= 680 -> "720p"
    height >= 460 -> "480p"
    else -> "${height}p"
}

/**
 * The top overlay: back, title and the picker chips drawn over the video.
 *
 * Resolution constrains the HLS ABR ladder via track selection (Auto clears
 * the constraint); subtitles attach the provider's sidecar tracks and pick by
 * language; the server chip re-resolves against another healthy server.
 * Any open menu is reported via [onAnyMenuOpen] so auto-hide stands down.
 */
@Composable
internal fun WatchTopBar(
    title: String,
    serverLabel: String,
    servers: List<String>,
    onSelectServer: (String) -> Unit,
    videoHeights: List<Int>,
    selectedHeight: Int?,
    onSelectHeight: (Int?) -> Unit,
    subtitles: List<SubtitleTrack>,
    selectedSubtitle: SubtitleTrack?,
    onSelectSubtitle: (SubtitleTrack?) -> Unit,
    onBack: () -> Unit,
    embeddedTextTracks: List<EmbeddedTextTrack> = emptyList(),
    selectedEmbeddedTextTrack: EmbeddedTextTrack? = null,
    onSelectEmbeddedTextTrack: (EmbeddedTextTrack?) -> Unit = {},
    audioTracks: List<AudioTrackOption> = emptyList(),
    selectedAudioTrack: AudioTrackOption? = null,
    onSelectAudioTrack: (AudioTrackOption?) -> Unit = {},
    onAnyMenuOpen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var resolutionMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }
    var audioMenu by remember { mutableStateOf(false) }
    var serverMenu by remember { mutableStateOf(false) }
    LaunchedEffect(resolutionMenu, subtitleMenu, audioMenu, serverMenu) {
        onAnyMenuOpen(resolutionMenu || subtitleMenu || audioMenu || serverMenu)
    }

    Row(
        modifier = modifier
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.chipModifier()) {
            IconBack(tint = Color.White)
        }
        Text(
            text = title,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            modifier = Modifier.weight(1f),
            overflow = TextOverflow.Ellipsis,
        )

        val qualityLabel = selectedHeight?.let(::resolutionLabel) ?: stringResource(R.string.auto)
        PickerChip(
            label = qualityLabel,
            contentDescription = stringResource(R.string.quality_picker_desc, qualityLabel),
            onClick = { resolutionMenu = true },
        ) {
            DropdownMenu(expanded = resolutionMenu, onDismissRequest = { resolutionMenu = false }) {
                SelectableDropdownMenuItem(
                    selected = selectedHeight == null,
                    onClick = { onSelectHeight(null); resolutionMenu = false },
                    text = { Text(stringResource(R.string.auto)) },
                    selectedLeadingIcon = { IconCheck() },
                )
                videoHeights.forEach { height ->
                    SelectableDropdownMenuItem(
                        selected = selectedHeight == height,
                        onClick = { onSelectHeight(height); resolutionMenu = false },
                        text = { Text(resolutionLabel(height)) },
                        selectedLeadingIcon = { IconCheck() },
                    )
                }
            }
        }

        // Sidecars win: embedded manifest tracks are only offered when the
        // source carries no sidecar subtitles.
        val showEmbedded = subtitles.isEmpty() && embeddedTextTracks.isNotEmpty()
        val subtitleLabel = when {
            subtitles.isNotEmpty() ->
                selectedSubtitle?.displayName?.ifBlank { selectedSubtitle.language } ?: "CC"
            selectedEmbeddedTextTrack != null -> selectedEmbeddedTextTrack.displayName
            else -> "CC"
        }
        val subtitleDescValue = when {
            subtitles.isNotEmpty() ->
                selectedSubtitle?.displayName?.ifBlank { selectedSubtitle.language }
                    ?: stringResource(R.string.subtitles_off)
            selectedEmbeddedTextTrack != null -> selectedEmbeddedTextTrack.displayName
            else -> stringResource(R.string.subtitles_off)
        }
        PickerChip(
            label = subtitleLabel,
            contentDescription = stringResource(R.string.subtitles_picker_desc, subtitleDescValue),
            leadingIcon = { IconLanguage(tint = Color.White, modifier = Modifier.size(16.dp)) },
            onClick = { subtitleMenu = true },
        ) {
            DropdownMenu(expanded = subtitleMenu, onDismissRequest = { subtitleMenu = false }) {
                SelectableDropdownMenuItem(
                    selected = selectedSubtitle == null && selectedEmbeddedTextTrack == null,
                    onClick = {
                        onSelectSubtitle(null)
                        onSelectEmbeddedTextTrack(null)
                        subtitleMenu = false
                    },
                    text = { Text(stringResource(R.string.subtitles_off)) },
                    selectedLeadingIcon = { IconCheck() },
                )
                if (showEmbedded) {
                    embeddedTextTracks.forEach { track ->
                        SelectableDropdownMenuItem(
                            selected = selectedEmbeddedTextTrack?.id == track.id,
                            onClick = { onSelectEmbeddedTextTrack(track); subtitleMenu = false },
                            text = { Text(track.displayName) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                } else {
                    subtitles.forEach { sub ->
                        SelectableDropdownMenuItem(
                            selected = selectedSubtitle?.url == sub.url,
                            onClick = { onSelectSubtitle(sub); subtitleMenu = false },
                            text = { Text(sub.displayName.ifBlank { sub.language }) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }

        if (audioTracks.size > 1) {
            val audioLabel = selectedAudioTrack?.displayName ?: stringResource(R.string.audio)
            PickerChip(
                label = audioLabel,
                contentDescription = stringResource(R.string.audio_picker_desc, audioLabel),
                leadingIcon = { IconVolumeUp(tint = Color.White, modifier = Modifier.size(16.dp)) },
                onClick = { audioMenu = true },
            ) {
                DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false }) {
                    SelectableDropdownMenuItem(
                        selected = selectedAudioTrack == null,
                        onClick = { onSelectAudioTrack(null); audioMenu = false },
                        text = { Text(stringResource(R.string.auto)) },
                        selectedLeadingIcon = { IconCheck() },
                    )
                    audioTracks.forEach { track ->
                        SelectableDropdownMenuItem(
                            selected = selectedAudioTrack?.id == track.id,
                            onClick = { onSelectAudioTrack(track); audioMenu = false },
                            text = { Text(track.displayName) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }

        if (servers.size > 1) {
            PickerChip(
                label = serverLabel,
                contentDescription = stringResource(R.string.server_picker_desc, serverLabel),
                onClick = { serverMenu = true },
            ) {
                DropdownMenu(expanded = serverMenu, onDismissRequest = { serverMenu = false }) {
                    servers.forEach { server ->
                        SelectableDropdownMenuItem(
                            selected = server.equals(serverLabel, ignoreCase = true),
                            onClick = { onSelectServer(server); serverMenu = false },
                            text = { Text(server) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerChip(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    leadingIcon: @Composable (() -> Unit)? = null,
    menu: @Composable () -> Unit,
) {
    Box {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics(mergeDescendants = true) { this.contentDescription = contentDescription },
            color = Color.Black.copy(alpha = 0.5f),
            shape = RoundedCornerShape(4.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leadingIcon?.invoke()
                Text(
                    text = label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconArrowDropDown(tint = Color.White)
            }
        }
        menu()
    }
}
