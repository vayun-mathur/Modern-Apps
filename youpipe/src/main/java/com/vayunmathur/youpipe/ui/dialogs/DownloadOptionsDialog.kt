package com.vayunmathur.youpipe.ui.dialogs

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.platform.DownloadManager
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.ui.AudioStream
import com.vayunmathur.youpipe.ui.VideoInfo
import com.vayunmathur.youpipe.ui.VideoStream
import com.vayunmathur.youpipe.ui.getVideoCodecName

/**
 * Download-options dialog, hosted as the `Route.DownloadOptionsDialog`
 * destination (`DialogPage()`). The route carries only the video identity;
 * the offered streams come from the loaded video state the video page left
 * in the ViewModel. Confirming enqueues the download here (the TV download
 * sheet's pattern): the progress UI underneath is driven by
 * [DownloadManager.activeDownloads], so no result needs to travel back.
 */
@Composable
fun DownloadOptionsDialog(
    backStack: NavBackStack<Route>,
    youPipeViewModel: YouPipeViewModel,
    videoID: Long,
) {
    val videoState by youPipeViewModel.videoState.collectAsState()
    val context = LocalContext.current

    if (videoState.data == null || videoState.videoStreams.isEmpty()) {
        // Pushed only once a video has loaded; without streams there is
        // nothing to choose, so the destination dismisses itself.
        LaunchedEffect(Unit) { backStack.pop() }
        return
    }

    val data = videoState.data ?: return
    DownloadOptionsDialogContent(
        videoStreams = videoState.videoStreams,
        audioStreams = videoState.audioStreams,
        onDismiss = { backStack.pop() },
        onDownload = { videoUrl, audioUrl ->
            DownloadManager.enqueueDownload(
                context,
                VideoInfo(
                    data.title, videoID, data.duration, data.views,
                    data.uploadDate, data.thumbnailURL, data.author,
                ),
                videoUrl,
                audioUrl,
            )
            backStack.pop()
        },
    )
}

/** The stateless download picker, rendered directly by screenshot captures and tests. */
@Composable
internal fun DownloadOptionsDialogContent(
    videoStreams: List<VideoStream>,
    audioStreams: List<AudioStream>,
    onDismiss: () -> Unit,
    onDownload: (videoUrl: String, audioUrl: String?) -> Unit,
) {
    var selectedVideoUrl by rememberSaveable {
        mutableStateOf((videoStreams.maxByOrNull { it.height } ?: videoStreams.first()).url)
    }
    val selectedVideoStream = videoStreams.firstOrNull { it.url == selectedVideoUrl }
        ?: videoStreams.maxByOrNull { it.height }
        ?: videoStreams.first()

    val languageEntriesDownload = remember(audioStreams) {
        audioStreams.map { it.language to (it.displayName ?: it.language) }
            .distinctBy { it.first }
            .sortedBy { it.first }
    }
    val languages = languageEntriesDownload.map { it.first }
    var selectedLanguage by rememberSaveable {
        mutableStateOf(
            audioStreams.maxByOrNull { it.bitrate }?.language ?: languages.firstOrNull() ?: "Default",
        )
    }
    // Always highest quality opus for selected language in download as well
    val selectedAudioStream = remember(audioStreams, selectedLanguage) {
        audioStreams.filter { it.language == selectedLanguage }.maxByOrNull { it.bitrate }
            ?: audioStreams.maxByOrNull { it.bitrate }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.download_options), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(16.dp))

                Text(stringResource(R.string.resolution), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                VideoQualityDropdown(
                    streams = videoStreams,
                    selected = selectedVideoStream,
                    onSelect = { selectedVideoUrl = it.url },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (languages.size > 1) {
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    AudioLanguageDropdown(
                        options = languageEntriesDownload,
                        selectedCode = selectedLanguage,
                        onSelect = { code -> selectedLanguage = code },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
                    TextButton(onClick = {
                        onDownload(selectedVideoStream.url, selectedAudioStream?.url)
                    }) { Text(stringResource(R.string.download)) }
                }
            }
        }
    }
}

/**
 * The download resolution picker, built from [OutlinedButton] + [DropdownMenu] rather than the
 * library's `ExposedDropdownMenu` wrapper, which currently recurses into itself.
 */
@Composable
private fun VideoQualityDropdown(
    streams: List<VideoStream>,
    selected: VideoStream,
    onSelect: (VideoStream) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(
                "${selected.quality} - ${Formatter.formatShortFileSize(context, selected.size)}",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconArrowDropDown()
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            streams.forEach { stream ->
                SelectableDropdownMenuItem(
                    selected = stream == selected,
                    onClick = {
                        onSelect(stream)
                        expanded = false
                    },
                    text = {
                        Text(
                            "${stream.quality} (${getVideoCodecName(stream.codec)}) - " +
                                Formatter.formatShortFileSize(context, stream.size),
                        )
                    },
                    selectedLeadingIcon = { IconCheck() },
                )
            }
        }
    }
}

/**
 * The download audio-language picker, built from [OutlinedButton] + [DropdownMenu] rather than
 * the library's `ExposedDropdownMenu` wrapper, which currently recurses into itself.
 */
@Composable
private fun AudioLanguageDropdown(
    options: List<Pair<String, String>>,
    selectedCode: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(
                options.find { it.first == selectedCode }?.second ?: selectedCode,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconArrowDropDown()
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (code, display) ->
                SelectableDropdownMenuItem(
                    selected = code == selectedCode,
                    onClick = {
                        onSelect(code)
                        expanded = false
                    },
                    text = { Text(display) },
                    selectedLeadingIcon = { IconCheck() },
                )
            }
        }
    }
}
