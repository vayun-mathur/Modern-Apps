package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.UserList
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.DetailUiState

/** Detail host: renders [DetailContent] with the repository notes section. */
@Composable
fun DetailScreen(
    state: DetailUiState,
    onBack: () -> Unit,
    onSeasonChange: (Int) -> Unit,
    onToggleWatchlist: () -> Unit,
    onPlay: (season: Int, episode: Int) -> Unit,
    onResolve: (season: Int, episode: Int) -> Unit,
    onAddNote: (String, Int) -> Unit,
    onOpenDetail: (MediaItem) -> Unit,
    onOpenAddons: () -> Unit,
    onRetry: () -> Unit = {},
    userLists: List<UserList> = emptyList(),
    onAddToList: (UserList) -> Unit = {},
    onCreateListAndAdd: (String) -> Unit = {},
) {
    DetailContent(
        state = state,
        onBack = onBack,
        onSeasonChange = onSeasonChange,
        onToggleWatchlist = onToggleWatchlist,
        onPlay = onPlay,
        onResolve = onResolve,
        onOpenDetail = onOpenDetail,
        onOpenAddons = onOpenAddons,
        onRetry = onRetry,
        userLists = userLists,
        onAddToList = onAddToList,
        onCreateListAndAdd = onCreateListAndAdd,
        notesSection = {
            state.detail?.let { detail ->
                NoteSection(
                    tmdbId = detail.tmdbId,
                    mediaType = detail.mediaType,
                    onAddNote = onAddNote,
                )
            }
        },
    )
}

@Composable
private fun NoteSection(
    tmdbId: Int,
    mediaType: MediaType,
    onAddNote: (String, Int) -> Unit,
) {
    val context = LocalContext.current
    val repository = remember(context) { UniflixRepository.get(context) }
    val notes by repository.notesFor(tmdbId, mediaType.name.lowercase()).collectAsState(initial = emptyList())
    var draft by rememberSaveable(tmdbId, mediaType) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.title_notes),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text(stringResource(R.string.add_a_note)) },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    if (draft.isNotBlank()) {
                        onAddNote(draft.trim(), 0)
                        draft = ""
                    }
                },
            ),
        )
        Button(
            onClick = {
                onAddNote(draft.trim(), 0)
                draft = ""
            },
            enabled = draft.isNotBlank(),
        ) { Text(stringResource(R.string.save_note)) }
        notes.forEach { note ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(note.body, modifier = Modifier.padding(12.dp))
            }
        }
    }
}
