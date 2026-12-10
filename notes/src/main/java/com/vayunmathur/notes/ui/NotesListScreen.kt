package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDragHandle
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.ReorderableItem
import com.vayunmathur.library.ui.ReorderableLazyListState
import com.vayunmathur.library.ui.rememberReorderableLazyListState
import com.vayunmathur.library.ui.reorderDragHandle
import com.vayunmathur.library.ui.animatedDp
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.domain.reorderNotes
import com.vayunmathur.notes.domain.tagCounts
import com.vayunmathur.notes.domain.tagKey
import com.vayunmathur.notes.ui.components.NoteTagsLine
import com.vayunmathur.notes.ui.components.TagFilterRow
import com.vayunmathur.notes.platform.NotesListActions
import com.vayunmathur.notes.platform.NotesListUiState

/**
 * The notes list, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NotesListScreen(
    state: NotesListUiState,
    actions: NotesListActions,
    /** Top-bar backup/restore buttons; empty in a preview, which has no database. */
    backupButtons: @Composable RowScope.() -> Unit = {},
) {
    // Search + tag filtering live in the ViewModel (debounced, off the main
    // thread, over precomputed haystacks); this screen only draws the
    // filtered flow it is handed via [NotesListUiState.filteredNotes].
    val searchQuery = state.searchQuery
    val tags = remember(state.notes) { tagCounts(state.notes.map { it.tags }) }
    // The selection only applies while some note still carries the tag.
    val activeTag = state.selectedTag?.let { sel -> tags.firstOrNull { tagKey(it.name) == tagKey(sel) }?.name }
    val filtered = state.filteredNotes

    val hapticFeedback = LocalHapticFeedback.current
    val selectedIds = remember { mutableStateListOf<Long>() }
    val isSelectionMode by remember { derivedStateOf { selectedIds.isNotEmpty() } }

    BackHandler(enabled = isSelectionMode) {
        selectedIds.clear()
    }
    BackHandler(enabled = !isSelectionMode && searchQuery.isNotEmpty()) {
        actions.setSearchQuery("")
    }
    BackHandler(enabled = !isSelectionMode && searchQuery.isEmpty() && activeTag != null) {
        actions.setSelectedTag(null)
    }

    LaunchedEffect(state.notes) {
        if (selectedIds.isNotEmpty()) {
            val liveIds = state.notes.mapTo(HashSet()) { it.id }
            selectedIds.retainAll { it in liveIds }
        }
    }

    val listState = rememberLazyListState()
    var localData by remember { mutableStateOf(filtered.sortedBy { it.position }) }

    val selectedIndices by remember {
        derivedStateOf {
            localData.mapIndexedNotNull { index, item ->
                if (item.id in selectedIds) index else null
            }
        }
    }
    val isContiguous by remember {
        derivedStateOf {
            selectedIndices.isEmpty() || selectedIndices.size == 1 ||
                (selectedIndices.last() - selectedIndices.first() == selectedIndices.size - 1)
        }
    }

    var hasDragged by remember { mutableStateOf(false) }
    // TagFilterRow occupies LazyColumn index 0 whenever any tag exists; hold
    // the count in a State because rememberReorderableLazyListState remembers
    // onMove keyed only on listState.
    val headerCount by rememberUpdatedState(if (tags.isNotEmpty()) 1 else 0)
    val reorderStateRef = remember { mutableStateOf<ReorderableLazyListState?>(null) }

    val reorderState = rememberReorderableLazyListState(listState, onMove = { from, to ->
        val draggedId = reorderStateRef.value?.draggingKey as? Long
        val fromIdx = draggedId?.let { id -> localData.indexOfFirst { it.id == id } }
            ?.takeIf { it >= 0 }
            ?: (from.index - headerCount)
        val toIdx = to.index - headerCount
        val moved = localData.reorderNotes(
            fromIdx = fromIdx,
            toIdx = toIdx,
            selectedIds = selectedIds.toSet(),
            isSelectionMode = isSelectionMode,
            isContiguous = isContiguous,
        )
        if (moved != null) {
            localData = moved
            hasDragged = true
            hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }).also { reorderStateRef.value = it }

    val isDragging = reorderState.isAnyItemDragging
    LaunchedEffect(filtered, isDragging) {
        if (!isDragging && !hasDragged) {
            localData = filtered.sortedBy { it.position }
        }
    }

    // Key on both isDragging and hasDragged so a fast drag whose start and stop
    // settle within one frame (before composition observes isDragging == true)
    // still persists the reordered list instead of leaving hasDragged stuck.
    LaunchedEffect(isDragging, hasDragged) {
        if (!isDragging && hasDragged) {
            actions.upsertAll(localData)
            hasDragged = false
        }
    }

    LazyListScaffold(
        isRefreshing = !state.hasLoaded,
        search = if (isSelectionMode) null else ScaffoldSearch(
            query = searchQuery,
            onQueryChange = { actions.setSearchQuery(it) },
            placeholder = stringResource(UiR.string.search),
        ),
        actions = backupButtons,
        topBar = if (!isSelectionMode) null else {
            {
                TopAppBar(
                    title = {
                        Text(
                            selectedIds.size.toString(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { selectedIds.clear() }) {
                            IconClose()
                        }
                    },
                    actions = {
                        val selectedNotes = localData.filter { it.id in selectedIds }
                        IconButton(onClick = {
                            selectedNotes.forEach { actions.delete(it) }
                            selectedIds.clear()
                        }) {
                            IconDelete()
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (state.showAddButton && !isSelectionMode) {
                FloatingActionButton(onClick = { actions.createNote() }) {
                    IconAdd()
                }
            }
        },
        state = listState,
    ) {
            // Tag filter used to pin under the bar; with search owning the bar's
            // title slot it now leads the list and scrolls with it.
            if (tags.isNotEmpty()) {
                item(key = "tag-filter") {
                    TagFilterRow(
                        tags = tags,
                        totalCount = state.notes.size,
                        selected = activeTag,
                        onSelect = { actions.setSelectedTag(it) },
                        onRenameClick = { actions.openRenameTag(it) },
                        onDeleteClick = { actions.openDeleteTag(it) },
                    )
                }
            }
            if (!state.hasLoaded && filtered.isEmpty()) {
                item(key = "loading") {
                    Box(Modifier.fillParentMaxSize())
                }
            }
            if (state.notes.isEmpty() && searchQuery.isBlank() && state.hasLoaded) {
                item(key = "empty") {
                    EmptyState(
                        title = stringResource(R.string.no_notes_yet),
                        modifier = Modifier.fillParentMaxSize(),
                    )
                }
            }
            if (filtered.isEmpty() && searchQuery.isNotBlank() && state.hasLoaded) {
                item(key = "no-results") {
                    EmptyState(
                        title = stringResource(R.string.no_results_for, searchQuery.trim()),
                        modifier = Modifier.fillParentMaxSize(),
                        action = {
                            Button(onClick = { actions.setSearchQuery("") }) {
                                Text(stringResource(R.string.clear_search))
                            }
                        },
                    )
                }
            }
            items(localData, key = { it.id }) { note ->
                val dragging = reorderState.draggingKey == note.id
                // Item root: follow the finger 1:1 while dragging; otherwise glide into place.
                val itemMod = if (dragging) {
                    Modifier
                        .zIndex(1f)
                        .graphicsLayer { translationY = reorderState.draggingItemTranslation }
                } else {
                    Modifier.animateItem()
                }
                val preview = remember(note.content) {
                    note.content.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                }
                ReorderableItem(reorderState, key = note.id, modifier = itemMod) { isDragging ->
                    val elevation = animatedDp(if (isDragging) 8.dp else 0.dp)
                    val isSelected = note.id in selectedIds
                    Surface(shadowElevation = elevation) {
                        ListItem(
                            content = {
                                Text(
                                    note.title.ifBlank { stringResource(R.string.untitled) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.sharedText("note-title-${note.id}"),
                                )
                            },
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    if (isSelectionMode) {
                                        if (isSelected) selectedIds.remove(note.id)
                                        else selectedIds.add(note.id)
                                    } else {
                                        actions.openNote(note.id)
                                    }
                                },
                                onLongClick = {
                                    if (!isSelectionMode) {
                                        selectedIds.add(note.id)
                                    }
                                }
                            ),
                            supportingContent = if (preview.isNotEmpty() || note.tags.isNotEmpty()) {
                                {
                                    Column {
                                        if (preview.isNotEmpty()) {
                                            Text(
                                                preview,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        NoteTagsLine(note.tags)
                                    }
                                }
                            } else {
                                null
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    // No drag handle while searching or tag-filtering: onMove reassigns
                                    // positions within the visible (filtered) subset and upsertAll persists
                                    // them, which would corrupt the global order of the hidden notes.
                                    if (searchQuery.isBlank() && activeTag == null && localData.size > 1 && selectedIds.size < localData.size && (!isSelectionMode || isContiguous)) {
                                        // Drag handle demoted from IconButton: the grip is
                                        // not a button — reorderDragHandle owns the gesture
                                        // (NoDeadClick lint).
                                        Box(
                                            modifier = Modifier.size(48.dp).reorderDragHandle(
                                                reorderState = reorderState,
                                                key = note.id,
                                                onDragStarted = {
                                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                                },
                                                onDragStopped = {
                                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                                },
                                            ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            IconDragHandle()
                                        }
                                    }
                                }
                            },
                            colors = ListItemDefaults.colors(
                                containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                            ),
                            elevation = ListItemDefaults.elevation(elevation = elevation),
                        )
                    }
                }
            }
    }
}
