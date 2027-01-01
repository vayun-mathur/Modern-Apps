package com.vayunmathur.musichoarder.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.data.QueueTrackEntity
import com.vayunmathur.musichoarder.data.TrackTagEdits

/** Inline audio Tag Editor dialog editing metadata before download or re-tagging in place after saving. */
@Composable
fun TagEditorDialog(
    track: QueueTrackEntity,
    onSave: (TrackTagEdits) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable(track.videoId) { mutableStateOf(track.title) }
    var artist by rememberSaveable(track.videoId) { mutableStateOf(track.artist) }
    var albumArtist by rememberSaveable(track.videoId) { mutableStateOf(track.albumArtist) }
    var album by rememberSaveable(track.videoId) { mutableStateOf(track.album) }
    var trackNum by rememberSaveable(track.videoId) {
        mutableStateOf(if (track.trackNumber > 0) track.trackNumber.toString() else "")
    }
    var trackTotal by rememberSaveable(track.videoId) {
        mutableStateOf(if (track.trackTotal > 0) track.trackTotal.toString() else "")
    }
    var year by rememberSaveable(track.videoId) { mutableStateOf(track.year) }
    var genre by rememberSaveable(track.videoId) { mutableStateOf(track.genre) }
    var lyrics by rememberSaveable(track.videoId) { mutableStateOf(track.lyrics) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tag_editor_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TagField(stringResource(R.string.tag_field_title), title) { title = it }
                TagField(stringResource(R.string.tag_field_artist), artist) { artist = it }
                TagField(stringResource(R.string.tag_field_album_artist), albumArtist) { albumArtist = it }
                TagField(stringResource(R.string.tag_field_album), album) { album = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TagField(
                        label = stringResource(R.string.tag_field_track_number),
                        value = trackNum,
                        modifier = Modifier.weight(1f),
                    ) { trackNum = it }
                    TagField(
                        label = stringResource(R.string.tag_field_track_total),
                        value = trackTotal,
                        modifier = Modifier.weight(1f),
                    ) { trackTotal = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TagField(
                        label = stringResource(R.string.tag_field_year),
                        value = year,
                        modifier = Modifier.weight(1f),
                    ) { year = it }
                    TagField(
                        label = stringResource(R.string.tag_field_genre),
                        value = genre,
                        modifier = Modifier.weight(1f),
                    ) { genre = it }
                }
                OutlinedTextField(
                    value = lyrics,
                    onValueChange = { lyrics = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                    label = { Text(stringResource(R.string.tag_field_lyrics)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val edits =
                        TrackTagEdits(
                            videoId = track.videoId,
                            title = title,
                            artist = artist,
                            albumArtist = albumArtist,
                            album = album,
                            trackNumber = trackNum.trim().toIntOrNull() ?: 0,
                            trackTotal = trackTotal.trim().toIntOrNull() ?: 0,
                            year = year,
                            genre = genre,
                            lyrics = lyrics,
                        )
                    onDismiss()
                    onSave(edits)
                },
                enabled = title.isNotBlank(),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun TagField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(label) },
    )
}
