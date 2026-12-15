package com.vayunmathur.flashcards.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconFolderOpen
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberSelectionState
import com.vayunmathur.library.util.sharedText

/**
 * The note list for one deck, with no dependency on the ViewModel or the back stack so it
 * can be rendered from a `@Preview` — see `src/screenshotTest`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoteListScreen(
    state: NoteListUiState,
    actions: NoteListActions,
    onImport: () -> Unit = {},
    /** Morphs the deck's name out of its row on the deck list. Null when nothing morphs into it. */
    deckNameSharedKey: Any? = null,
    /** Seeds the search query so screenshot previews can capture the no-matches empty state. */
    initialQuery: String = "",
    /** Seeds active multi-selection so screenshot previews can capture the contextual bar. */
    initialSelectedIds: Set<Long> = emptySet(),
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var selectedTags by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    val selection = rememberSelectionState<Long>()
    remember(initialSelectedIds) {
        if (initialSelectedIds.isNotEmpty()) selection.selectAll(initialSelectedIds)
        true
    }
    var overflow by remember { mutableStateOf(false) }

    BackHandler(enabled = selection.isActive) { selection.clear() }
    LaunchedEffect(selection.isActive) { overflow = false }

    val byQuery = if (query.isBlank()) {
        state.notes
    } else {
        state.notes.filter {
            it.note.flds.contains(query, true) || it.note.tags.contains(query, true)
        }
    }
    val filtered = if (selectedTags.isEmpty()) {
        byQuery
    } else {
        byQuery.filter { row ->
            val tags = row.note.tags.split(" ").toSet()
            selectedTags.all { it in tags }
        }
    }
    val plainList = query.isNotBlank() || selectedTags.isNotEmpty() || selection.isActive

    AppScaffold(
        isRefreshing = !state.hasLoaded,
        search = if (!selection.isActive && state.notes.isNotEmpty()) ScaffoldSearch(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.search),
        ) else null,
        title = {
            if (selection.isActive) {
                Text(
                    pluralStringResource(R.plurals.selected_count, selection.count, selection.count),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    state.deckName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (deckNameSharedKey == null) Modifier else Modifier.sharedText(deckNameSharedKey),
                )
            }
        },
        onNavigateBack = { if (selection.isActive) selection.clear() else actions.back() },
        actions = {
            if (selection.isActive) {
                val ids = { selection.selected.toList() }
                IconButton(onClick = {
                    val ids = selection.selected.toList()
                    selection.clear()
                    actions.openMoveNotesDialog(ids)
                }) { IconFolderOpen() }
                IconButton(onClick = { actions.setSuspended(ids(), true); selection.clear() }) {
                    IconVisibilityOff()
                }
                IconButton(onClick = { actions.deleteNotes(ids()); selection.clear() }) { IconDelete() }
                IconButton(onClick = { overflow = true }) { IconMoreVert() }
                DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.add_tag)) },
                        onClick = {
                            overflow = false
                            val ids = selection.selected.toList()
                            selection.clear()
                            actions.openTagDialog(ids, addTag = true)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.remove_tag)) },
                        onClick = {
                            overflow = false
                            val ids = selection.selected.toList()
                            selection.clear()
                            actions.openTagDialog(ids, addTag = false)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.unsuspend)) },
                        onClick = {
                            overflow = false
                            actions.setSuspended(selection.selected.toList(), false)
                            selection.clear()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reset_scheduling)) },
                        onClick = {
                            overflow = false
                            val ids = selection.selected.toList()
                            selection.clear()
                            actions.openResetSchedulingDialog(ids)
                        },
                    )
                }
            } else {
                IconButton(onClick = onImport) { IconUpload() }
                IconButton(onClick = { actions.share() }) { IconShare() }
                IconButton(onClick = { overflow = true }) { IconMoreVert() }
                DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.custom_study)) },
                        onClick = { overflow = false; actions.openCustomStudyDialog(selectedTags) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.export_csv)) },
                        onClick = { overflow = false; actions.exportCsv() },
                    )
                }
            }
        },
        floatingActionButton = {
            if (!selection.isActive) {
                FloatingActionButton(onClick = { actions.addNote() }) { IconAdd() }
            }
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            Column(Modifier.fillMaxSize()) {
                if (state.dueCount > 0 && !selection.isActive) {
                    Button(
                        onClick = { actions.study(selectedTags) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.study))
                    }
                }
                if (state.tags.isNotEmpty()) {
                    TagFilterRow(
                        tags = state.tags,
                        selected = selectedTags,
                        onToggle = { tag ->
                            selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag
                        },
                    )
                }
                when {
                    !state.hasLoaded && state.notes.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize(),
                    )
                    state.notes.isEmpty() -> EmptyState(
                        title = stringResource(R.string.no_cards),
                        message = stringResource(R.string.no_cards_hint),
                        icon = { IconAdd() },
                        modifier = Modifier.fillMaxSize(),
                    )
                    filtered.isEmpty() -> EmptyState(
                        title = stringResource(R.string.no_matching_cards),
                        modifier = Modifier.fillMaxSize(),
                    )
                    !plainList -> ReorderableNoteList(filtered, actions, selection)
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = if (selection.isActive) 0.dp else 88.dp),
                    ) {
                        items(filtered, key = { it.note.id }) { row ->
                            NoteRowItem(
                                row = row,
                                selection = selection,
                                onOpen = {
                                    if (selection.isActive) {
                                        selection.toggle(row.note.id)
                                    } else {
                                        actions.openNote(row.note.id)
                                    }
                                },
                                onLongPress = { selection.toggle(row.note.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private val StringSetSaver: Saver<Set<String>, ArrayList<String>> = Saver(
    save = { ArrayList(it) },
    restore = { it.toSet() },
)
