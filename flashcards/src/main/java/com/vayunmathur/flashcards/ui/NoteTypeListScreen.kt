package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text

@Composable
fun NoteTypeListScreen(state: NoteTypeListUiState, actions: NoteTypeListActions) {
    AppScaffold(
        title = stringResource(R.string.manage_note_types),
        onNavigateBack = { actions.back() },
        floatingActionButton = {
            FloatingActionButton(onClick = { actions.addNoteType() }) { IconAdd() }
        },
    ) { paddingValues ->
        val layoutDirection = LocalLayoutDirection.current
        DesktopMaxWidthContainer {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = paddingValues.calculateStartPadding(layoutDirection),
                    top = paddingValues.calculateTopPadding(),
                    end = paddingValues.calculateEndPadding(layoutDirection),
                    bottom = paddingValues.calculateBottomPadding() + 88.dp,
                ),
            ) {
                items(state.noteTypes, key = { it.id }) { summary ->
                    val builtIn = summary.id in FlashcardsViewModel.BUILT_IN_NOTE_TYPE_IDS
                    ListItem(
                        headlineContent = {
                            Text(summary.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            Text(
                                pluralStringResource(
                                    R.plurals.note_type_summary,
                                    summary.noteCount,
                                    summary.fieldCount,
                                    summary.templateCount,
                                    summary.noteCount,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            if (!builtIn) {
                                IconButton(onClick = {
                                    actions.openDeleteNoteTypeDialog(summary.id, summary.name, summary.noteCount)
                                }) { IconDelete() }
                            }
                        },
                        modifier = Modifier.clickable { actions.openNoteType(summary.id) },
                    )
                }
            }
        }
    }
}
