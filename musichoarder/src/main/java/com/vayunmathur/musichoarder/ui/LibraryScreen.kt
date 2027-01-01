package com.vayunmathur.musichoarder.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.data.QueueTrackEntity
import com.vayunmathur.musichoarder.platform.HoarderAction
import com.vayunmathur.musichoarder.ui.components.LibraryTrackRow

/** Completed hoard library history tab with inline search filtering and tag editing. */
@Composable
fun LibraryScreen(
    tracks: List<QueueTrackEntity>,
    query: String,
    onAction: (HoarderAction) -> Unit,
    onEditTags: (videoId: String) -> Unit,
    onClearCompleted: () -> Unit,
) {
    val needle = query.trim()
    val filtered =
        if (needle.isEmpty()) {
            tracks
        } else {
            tracks.filter { track ->
                track.title.contains(needle, ignoreCase = true) ||
                    track.artist.contains(needle, ignoreCase = true) ||
                    track.album.contains(needle, ignoreCase = true)
            }
        }

    AppScaffold(
        title = stringResource(R.string.tab_library),
        search =
            ScaffoldSearch(
                query = query,
                onQueryChange = { onAction(HoarderAction.UpdateLibraryQuery(it)) },
                placeholder = stringResource(R.string.search),
            ),
        actions = {
            if (tracks.isNotEmpty()) {
                IconButton(onClick = onClearCompleted) { IconDelete() }
            }
        },
    ) { padding ->
        when {
            filtered.isNotEmpty() ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(filtered, key = { it.videoId }) { track ->
                        LibraryTrackRow(
                            track = track,
                            onEditTags = { onEditTags(track.videoId) },
                        )
                    }
                }
            tracks.isNotEmpty() ->
                EmptyState(
                    title = stringResource(R.string.library_search_empty),
                    icon = { IconLibraryMusic() },
                    modifier = Modifier.padding(padding),
                )
            else ->
                EmptyState(
                    title = stringResource(R.string.library_empty_title),
                    message = stringResource(R.string.library_empty_message),
                    icon = { IconLibraryMusic() },
                    modifier = Modifier.padding(padding),
                )
        }
    }
}
