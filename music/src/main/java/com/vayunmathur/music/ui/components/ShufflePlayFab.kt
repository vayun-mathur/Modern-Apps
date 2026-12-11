package com.vayunmathur.music.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconShuffle
import com.vayunmathur.library.ui.PopVisibility
import com.vayunmathur.music.R
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.ui.SOURCE_ALL_SONGS
import com.vayunmathur.music.ui.SOURCE_ALL_SONGS_NAME

@Composable
fun ShufflePlayFab(musicViewModel: MusicViewModel) {
    val allSongs by musicViewModel.music.collectAsState()

    ShufflePlayFab(allSongs) {
        musicViewModel.playShuffled(allSongs, sourceId = SOURCE_ALL_SONGS, sourceName = SOURCE_ALL_SONGS_NAME)
    }
}

/** Shuffle-everything FAB. Hidden while the library is still empty. */
@Composable
fun ShufflePlayFab(
    songs: List<Music>,
    onShuffle: () -> Unit,
) {
    val description = stringResource(R.string.a11y_shuffle_all)
    PopVisibility(visible = songs.isNotEmpty()) {
        FloatingActionButton(
            onClick = onShuffle,
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            IconShuffle()
        }
    }
}
