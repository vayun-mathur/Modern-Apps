package com.vayunmathur.watch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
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
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!state.listenerGranted) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.media_listener_needed))
                        Button(onClick = onGrantListener) { Text(stringResource(R.string.grant_listener)) }
                    }
                }
            }
            if (state.sessions.isEmpty()) {
                Text(stringResource(R.string.media_nothing_playing))
            } else {
                state.sessions.forEach { session ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(session.title.ifEmpty { session.appLabel })
                            if (session.artist.isNotEmpty()) Text(session.artist)
                            Text(session.appLabel)
                            Text(
                                if (session.isPlaying) {
                                    stringResource(
                                        R.string.media_playing,
                                    )
                                } else {
                                    stringResource(R.string.media_paused)
                                },
                            )
                        }
                    }
                }
            }
            Text(stringResource(R.string.media_volume, state.volume, state.maxVolume))
        }
    }
}
