package com.vayunmathur.flashcards.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.MediaStore
import com.vayunmathur.flashcards.platform.deleteNoteImpl
import com.vayunmathur.flashcards.platform.noteByIdImpl
import com.vayunmathur.flashcards.platform.saveNoteImpl
import com.vayunmathur.flashcards.platform.setNoteSuspendedImpl
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Binds the note with [noteId] (0 for a new note) in [deckId] to the stateless
 * [NoteEditScreen]: resolves the available note types + decks and saves via the ViewModel.
 */
@Composable
fun NoteEditPage(
    backStack: NavBackStack<Route>,
    viewModel: FlashcardsViewModel,
    deckId: Long,
    noteId: Long,
) {
    val dbNote by remember(noteId) { viewModel.noteByIdImpl(noteId) }
        .collectAsStateWithLifecycle(null)
    val noteTypes by viewModel.noteTypes.collectAsStateWithLifecycle()
    val decks by viewModel.decks.collectAsStateWithLifecycle()
    val allCards by viewModel.cards.collectAsStateWithLifecycle()

    val configs = noteTypes.map { NoteTypeConfig(it.noteType.id, it.noteType.name, it.fields.map { f -> f.name }) }
    val isNew = noteId == 0L
    val noteCards = allCards.filter { it.noteId == noteId }
    val suspended = noteCards.isNotEmpty() && noteCards.all { it.isSuspended }

    val context = LocalContext.current
    val media = remember { MediaStore(context) }
    val scope = rememberCoroutineScope()
    var pendingInsert by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val callback = pendingInsert
        pendingInsert = null
        if (uri != null && callback != null) {
            scope.launch {
                val name = withContext(Dispatchers.IO) { media.import(context, uri) }
                if (name != null) {
                    callback(name)
                } else {
                    AppMessages.show(context.getString(R.string.import_failed))
                }
            }
        }
    }

    val actions = remember(backStack, viewModel, deckId, noteId) {
        object : NoteEditActions {
            override fun back() { backStack.pop() }
            override fun save(noteTypeId: Long, deckId: Long, fieldValues: List<String>, tags: String) {
                viewModel.saveNoteImpl(noteId, noteTypeId, deckId, fieldValues, tags)
                backStack.pop()
            }
            override fun deleteNote() {
                dbNote?.let { viewModel.deleteNoteImpl(it) }
                backStack.pop()
            }
            override fun setSuspended(suspended: Boolean) {
                viewModel.setNoteSuspendedImpl(noteId, suspended)
            }
        }
    }

    key(deckId, noteId) {
        NoteEditScreen(
            state = NoteEditUiState(
                initialNoteTypeId = dbNote?.noteTypeId
                    ?: configs.firstOrNull()?.id
                    ?: FlashcardsViewModel.BASIC_NOTE_TYPE_ID,
                initialDeckId = dbNote?.deckId ?: deckId,
                initialFieldValues = dbNote?.fieldList ?: emptyList(),
                initialTags = dbNote?.tags.orEmpty(),
                isNew = isNew,
                isSuspended = suspended,
                noteTypes = configs,
                decks = decks.map { DeckOption(it.id, it.name) },
            ),
            actions = actions,
            onPickImage = { insert ->
                pendingInsert = insert
                imagePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
        )
    }
}

@Composable
internal fun <T> DropdownField(
    label: String,
    selected: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics(mergeDescendants = true) {}
                .clickable(role = Role.DropdownList) { expanded = true }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium)
                Text(
                    selected.ifBlank { "—" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconArrowDropDown()
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}
