package com.vayunmathur.podcasts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconBook
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFolderOpen
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.ui.components.AudiobookRow
import java.util.Locale

/** Local Audiobooks library supporting SAF file/folder import with resume progress & chapters. */
@Composable
fun AudiobooksScreen(
    state: PodcastsUiState,
    onAction: (PodcastAction) -> Unit,
    onOpenAudiobook: (String) -> Unit,
    launchers: PodcastsSafLaunchers,
) {
    val q = state.searchQuery.trim().lowercase(Locale.US)
    val books =
        state.audiobooks.filter { book ->
            q.isEmpty() ||
                book.title.lowercase(Locale.US).contains(q) ||
                book.author.lowercase(Locale.US).contains(q)
        }

    AppScaffold(
        title = stringResource(R.string.audiobooks_title),
        search =
            ScaffoldSearch(
                query = state.searchQuery,
                onQueryChange = { onAction(PodcastAction.Search(it)) },
                placeholder = stringResource(R.string.search),
            ),
        actions = {
            IconButton(onClick = launchers.onImportAudiobookFile) { IconAdd() }
            IconButton(onClick = launchers.onImportAudiobookFolder) { IconFolderOpen() }
        },
    ) { padding ->
        if (books.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.audiobooks_empty_title),
                message = stringResource(R.string.audiobooks_empty_message),
                icon = { IconBook() },
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = launchers.onImportAudiobookFile) {
                            Text(stringResource(R.string.audiobooks_import_file))
                        }
                        OutlinedButton(onClick = launchers.onImportAudiobookFolder) {
                            Text(stringResource(R.string.audiobooks_import_folder))
                        }
                    }
                },
                modifier = Modifier.padding(padding),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(books, key = { it.id }) { book ->
                    AudiobookRow(
                        book = book,
                        onOpen = { onOpenAudiobook(book.id) },
                        onPlay = { onAction(PodcastAction.PlayAudiobook(book)) },
                    )
                }
            }
        }
    }
}
