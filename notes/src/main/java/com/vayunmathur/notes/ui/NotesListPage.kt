package com.vayunmathur.notes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.ui.BackupButtons
import com.vayunmathur.library.ui.FullyDrawnWhen
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.noteDbConfigs
import com.vayunmathur.notes.platform.NotesListActions
import com.vayunmathur.notes.platform.NotesListUiState
import com.vayunmathur.notes.platform.NotesViewModel

/** Binds [NotesViewModel] and the nav back stack to the stateless [NotesListScreen]. */
@Composable
fun NotesListPage(backStack: NavBackStack<Route>, viewModel: NotesViewModel) {
    val context = LocalContext.current
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val filteredNotes by viewModel.filteredNotes.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedTag by viewModel.selectedTag.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoadedNotes.collectAsStateWithLifecycle()
    // TTFD: hasLoaded flips on the first DAO emission, i.e. the list (or its
    // loaded-empty state) is on screen and interactive — not first frame.
    FullyDrawnWhen(ready = hasLoaded)

    val actions = remember(backStack, viewModel) {
        object : NotesListActions {
            override fun openNote(id: Long) { backStack.pushOrReplace(Route.Note(id)) }
            override fun createNote() { backStack.pushOrReplace(Route.Note(0)) }
            override fun delete(note: Note) { viewModel.delete(note) }
            override fun upsertAll(notes: List<Note>) { viewModel.upsertAll(notes) }
            override fun renameTag(from: String, to: String) { viewModel.renameTag(from, to) }
            override fun deleteTag(tag: String) { viewModel.deleteTag(tag) }
            override fun openRenameTag(tag: String) { backStack.add(Route.RenameTagDialog(tag)) }
            override fun openDeleteTag(tag: String) { backStack.add(Route.DeleteTagDialog(tag)) }
            override fun setSearchQuery(query: String) { viewModel.setSearchQuery(query) }
            override fun setSelectedTag(tag: String?) { viewModel.setSelectedTag(tag) }
        }
    }

    NotesListScreen(
        state = NotesListUiState(
            notes = notes,
            filteredNotes = filteredNotes,
            searchQuery = searchQuery,
            selectedTag = selectedTag,
            showAddButton = backStack.last() !is Route.Note,
            hasLoaded = hasLoaded,
        ),
        actions = actions,
        // Passed in rather than built inside the screen: the backup buttons need the
        // database passphrase, which only exists on a real device.
        backupButtons = {
            BackupButtons(
                dbConfigs = remember { noteDbConfigs(context) },
                dbCodec = SqlCipherDbCodec,
                extraFiles = remember { com.vayunmathur.notes.platform.NoteImageStore.backupFiles(context) },
                extraFilesMapping = remember {
                    val dir = com.vayunmathur.notes.platform.NoteImageStore.backupFiles(context).single()
                    mapOf(dir.name to dir)
                }
            )
        },
    )
}
