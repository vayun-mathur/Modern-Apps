package com.vayunmathur.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.domain.JOURNAL_PAGE_COUNT
import com.vayunmathur.notes.domain.journalPageForDate
import com.vayunmathur.notes.platform.JournalActions
import com.vayunmathur.notes.platform.JournalUiState
import com.vayunmathur.notes.platform.NoteActions
import com.vayunmathur.notes.platform.NoteUiState
import com.vayunmathur.notes.platform.NotesListActions
import com.vayunmathur.notes.platform.NotesListUiState
import com.vayunmathur.notes.ui.components.NoteEditorBody
import com.vayunmathur.notes.ui.dialogs.DeleteNoteDialog
import com.vayunmathur.notes.ui.dialogs.JournalDatePickerDialog
import com.vayunmathur.notes.ui.dialogs.RenameTagDialog
import kotlinx.datetime.LocalDate

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val WIDE_PHONE = "spec:width=720dp,height=891dp,dpi=420"

/**
 * Translation-context screenshots for `:notes` (`group = "translate"`).
 *
 * Covers non-store states (empty list, search no-results, multi-select mode,
 * wide detail placeholder, external note editor, ink editor, tag merge and
 * tag limit warnings, and transient snackbars) so every translatable string
 * carries an exact red-box bounding rect in `metadata_data/photos/notes/strings.json`.
 */
class TranslatePreviews {
    private val samples =
        listOf(
            Note(
                id = 1,
                title = "Weekend plans",
                content = "Saturday: farmers market + hike at Twin Peaks.",
                position = 0.0,
                tags = listOf("Personal", "Plans"),
            ),
            Note(
                id = 2,
                title = "",
                content = "Quick jotted reminder with no heading yet.",
                position = 1.0,
                tags = listOf("Work"),
            ),
            Note(
                id = 3,
                title = "Books to read",
                content = "Project Hail Mary, Piranesi, Thinking in Systems.",
                position = 2.0,
            ),
        )

    @PreviewTest
    @Preview(name = "90-empty-list", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyList() {
        DynamicTheme(darkTheme = true) {
            NotesListScreen(
                state = NotesListUiState(notes = emptyList(), hasLoaded = true),
                actions = NotesListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-search-no-results", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SearchNoResults() {
        DynamicTheme(darkTheme = true) {
            NotesListScreen(
                state =
                    NotesListUiState(
                        notes = samples,
                        filteredNotes = emptyList(),
                        searchQuery = "quantum",
                        hasLoaded = true,
                    ),
                actions = NotesListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-selection-mode", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92SelectionMode() {
        DynamicTheme(darkTheme = true) {
            NotesListScreen(
                state = NotesListUiState(notes = samples, hasLoaded = true),
                actions = NotesListActions.Noop,
                initialSelectedIds = listOf(1L, 2L),
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                NoteDetailPlaceholder(onCreateNote = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-external-note", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ExternalNote() {
        DynamicTheme(darkTheme = true) {
            ExternalNoteContent(
                title = "",
                content = "# Shared draft\n\nOpened from another app for quick edits.",
                isSaving = false,
                isAdding = false,
                onNavigateBack = {},
                onSave = {},
                onAddToApp = {},
                onContentChange = {},
                snackbarHost = {
                    PreviewSnackbarStack(
                        messages =
                            listOf(
                                stringResource(R.string.external_saved),
                                stringResource(R.string.external_save_failed),
                                stringResource(R.string.external_read_failed),
                            ),
                    )
                },
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "95-ink-editor", device = WIDE_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95InkEditor() {
        DynamicTheme(darkTheme = true) {
            val doneLabel = stringResource(R.string.done)
            AppScaffold(
                title = stringResource(R.string.drawing),
                onClose = {},
                actions = {
                    IconButton(
                        onClick = {},
                        modifier = Modifier.semantics { contentDescription = doneLabel },
                    ) { IconCheck() }
                },
                bottomBar = {
                    InkToolbar(
                        tool = InkTool.Pen,
                        onToolChange = {},
                        color = inkColors.first(),
                        onColorChange = {},
                        width = 6f,
                        onWidthChange = {},
                        canUndo = false,
                        canRedo = false,
                        onUndo = {},
                        onRedo = {},
                    )
                },
            ) { padding ->
                Box(
                    Modifier
                        .padding(padding)
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-rename-tag-merge", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96RenameTagMerge() {
        DynamicTheme(darkTheme = true) {
            RenameTagDialog(
                tag = "Work",
                existingTags = listOf("Personal", "Work", "Plans"),
                onRename = {},
                onDismiss = {},
                initialInput = "Personal",
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-note-tag-limit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97NoteTagLimit() {
        DynamicTheme(darkTheme = true) {
            NoteScreen(
                state =
                    NoteUiState(
                        title = "",
                        blocks =
                            listOf(
                                NoteBlock.Image(fileName = "preview-image.jpg", id = "preview-img-1"),
                                NoteBlock.Text(
                                    markdown = "Notes with maximum tags and an image block.",
                                    id = "preview-txt-1",
                                ),
                            ),
                        tags = (1..20).map { "Tag $it" },
                        knownTags = listOf("Personal", "Work"),
                    ),
                actions = NoteActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-note-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98NoteSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                NoteScreen(
                    state =
                        NoteUiState(
                            title = "Weekend plans",
                            blocks =
                                listOf(
                                    NoteBlock.Text(markdown = "Saturday: farmers market.", id = "snackbar-txt-1"),
                                ),
                            tags = listOf("Personal"),
                            knownTags = listOf("Personal", "Work"),
                        ),
                    actions = NoteActions.Noop,
                )
                PreviewSnackbarStack(
                    messages =
                        listOf(
                            stringResource(R.string.import_image_failed),
                            stringResource(R.string.copy_note_failed),
                            stringResource(R.string.share_note_failed),
                            stringResource(R.string.import_file_failed),
                            stringResource(R.string.no_app_found),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-delete-note-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DeleteNoteDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteNoteDialog(
                count = 1,
                noteTitle = "Weekend plans",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-delete-note-dialog-multiple", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100DeleteNotesDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteNoteDialog(
                count = 3,
                noteTitle = "",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-journal-date-picker-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101JournalDatePickerDialog() {
        val today = LocalDate(2027, 1, 1)
        DynamicTheme(darkTheme = true) {
            JournalDatePickerDialog(
                initialDate = today,
                maxDate = today,
                entryDates = setOf("2027-01-01", "2026-12-31"),
                onSelectDate = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-journal-past-day", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102JournalPastDay() {
        val today = LocalDate(2027, 1, 1)
        val yesterday = LocalDate(2026, 12, 31)
        DynamicTheme(darkTheme = true) {
            val pagerState =
                rememberPagerState(
                    initialPage = journalPageForDate(yesterday, today),
                    pageCount = { JOURNAL_PAGE_COUNT },
                )
            JournalScreen(
                state =
                    JournalUiState(
                        today = today,
                        selectedDate = yesterday,
                        currentDayHasContent = true,
                    ),
                actions = JournalActions.Noop,
                pagerState = pagerState,
            ) { _, _ ->
                NoteEditorBody(
                    state =
                        NoteUiState(
                            title = "Year-end reflections",
                            blocks =
                                listOf(
                                    NoteBlock.Text(
                                        markdown = "Wrapped up the year with dinner and fireworks.",
                                        id = "journal-past-body",
                                    ),
                                ),
                        ),
                    actions = NoteActions.Noop,
                )
            }
        }
    }
}

@Composable
private fun PreviewSnackbarStack(
    messages: List<String>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        messages.forEach { msg ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
    }
}
