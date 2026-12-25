package com.vayunmathur.notes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.ui.BackupButtons
import com.vayunmathur.library.ui.FullyDrawnWhen
import com.vayunmathur.library.ui.IconBackup
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRestore
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.noteDbConfigs
import com.vayunmathur.notes.platform.NoteImageStore
import com.vayunmathur.notes.platform.NotesListActions
import com.vayunmathur.notes.platform.NotesListUiState
import com.vayunmathur.notes.platform.NotesViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "NotesListPage"

private data class BackupInputs(
    val dbConfigs: List<Pair<String, String>>,
    val extraFiles: List<File>,
    val extraFilesMapping: Map<String, File>,
)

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

    // Load DB passphrase (KeyStore/SharedPrefs) and image dir off the main thread.
    val backupInputs by produceState<BackupInputs?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) {
            @Suppress("TooGenericExceptionCaught")
            try {
                val configs = noteDbConfigs(context)
                val files = NoteImageStore.backupFiles(context)
                val dir = files.single()
                BackupInputs(configs, files, mapOf(dir.name to dir))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Failed preparing backup config", e)
                null
            }
        }
    }

    val actions = remember(backStack, viewModel) {
        object : NotesListActions {
            override fun openNote(id: Long) { backStack.pushOrReplace(Route.Note(id)) }
            override fun createNote() { backStack.pushOrReplace(Route.Note(0)) }
            override fun delete(note: Note) { viewModel.delete(note) }
            override fun openDeleteNotes(notes: List<Note>) {
                if (notes.isEmpty()) return
                val singleTitle =
                    notes
                        .singleOrNull()
                        ?.title
                        ?.trim()
                        .orEmpty()
                backStack.pushOrReplace(
                    Route.DeleteNoteDialog(
                        noteIds = notes.mapNotNull { it.id.takeIf { id -> id != 0L } },
                        syncIds = notes.mapNotNull { it.syncId.takeIf { syncId -> syncId.isNotBlank() } },
                        noteTitle = singleTitle,
                        popNoteRoute = false,
                    ),
                )
            }
            override fun upsertAll(notes: List<Note>) { viewModel.upsertAll(notes) }
            override fun renameTag(from: String, to: String) { viewModel.renameTag(from, to) }
            override fun deleteTag(tag: String) { viewModel.deleteTag(tag) }
            override fun openRenameTag(tag: String) { backStack.add(Route.RenameTagDialog(tag)) }
            override fun openDeleteTag(tag: String) { backStack.add(Route.DeleteTagDialog(tag)) }
            override fun setSearchQuery(query: String) { viewModel.setSearchQuery(query) }
            override fun setSelectedTag(tag: String?) { viewModel.setSelectedTag(tag) }
        }
    }

    val topContentRoute =
        backStack.backStack.lastOrNull {
            it !is Route.DeleteNoteDialog && it !is Route.RenameTagDialog && it !is Route.DeleteTagDialog
        }
    val activeNoteId = (topContentRoute as? Route.Note)?.id?.takeIf { it != 0L }

    NotesListScreen(
        state = NotesListUiState(
            notes = notes,
            filteredNotes = filteredNotes,
            searchQuery = searchQuery,
            selectedTag = selectedTag,
            showAddButton = topContentRoute !is Route.Note,
            activeNoteId = activeNoteId,
            hasLoaded = hasLoaded,
        ),
        actions = actions,
        // Passed in rather than built inside the screen: the backup buttons need the
        // database passphrase, which only exists on a real device.
        backupButtons = {
            val inputs = backupInputs
            if (inputs != null) {
                BackupButtons(
                    dbConfigs = inputs.dbConfigs,
                    dbCodec = SqlCipherDbCodec,
                    extraFiles = inputs.extraFiles,
                    extraFilesMapping = inputs.extraFilesMapping,
                )
            } else {
                IconButton(onClick = {}, enabled = false) { IconBackup() }
                IconButton(onClick = {}, enabled = false) { IconRestore() }
            }
        },
    )
}
