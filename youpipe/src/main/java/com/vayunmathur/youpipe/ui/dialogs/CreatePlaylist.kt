package com.vayunmathur.youpipe.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.platform.YouPipeViewModel

/** Dialog to create a new playlist. Disabled while blank or a duplicate name. */
@Composable
fun CreatePlaylist(backStack: NavBackStack<Route>, youPipeViewModel: YouPipeViewModel) {
    val playlists by youPipeViewModel.playlists.collectAsStateWithLifecycle()
    CreatePlaylistDialogContent(
        existingNames = playlists.map { it.name },
        onCreate = { name ->
            youPipeViewModel.playlistOps.createPlaylist(name)
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}

/** The stateless create-playlist form, rendered directly by screenshot captures and tests. */
@Composable
internal fun CreatePlaylistDialogContent(
    existingNames: List<String>,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    val trimmed = name.trim()
    val canCreate = trimmed.isNotEmpty() && trimmed !in existingNames

    Dialog(onDismiss) {
        Card {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.title_create_playlist),
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    name,
                    { name = it },
                    label = { Text(stringResource(R.string.label_playlist_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (canCreate) onCreate(trimmed) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    { onCreate(trimmed) },
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = canCreate,
                ) {
                    Text(stringResource(UiR.string.create))
                }
            }
        }
    }
}
