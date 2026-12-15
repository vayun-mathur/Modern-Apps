package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.data.FIELD_SEPARATOR
import com.vayunmathur.flashcards.data.Note
import com.vayunmathur.flashcards.ui.dialogs.MoveDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.TagDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconDashboard
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconStyle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.rememberNavBackStack

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-only screenshot captures (`group = "translate"`) covering non-store UI
 * states — empty states, contextual selection, overflow menus, dialogs, and snackbars —
 * so `metadata_data/photos/flashcards/strings.json` provides exact red-box context for
 * every translatable UI string without cluttering F-Droid store listings.
 */
class TranslatePreviews {

    private fun note(id: Long, front: String, back: String, suspended: Boolean = false) = NoteRow(
        note = Note(
            id = id,
            noteTypeId = 1,
            deckId = 1,
            guid = "tr-$id",
            flds = "$front$FIELD_SEPARATOR$back",
            sortField = front,
            position = id.toDouble(),
        ),
        cardCount = 1,
        suspended = suspended,
    )

    private val noteSamples = listOf(
        note(1, "la manzana", "the apple", suspended = true),
        note(2, "el perro", "the dog"),
        note(3, "la biblioteca", "the library"),
    )

    private val presetSamples = listOf(
        DeckPreset("Intensive", newPerDay = 30, maxReviews = 300, desiredRetention = 0.92),
        DeckPreset("Light review", newPerDay = 10, maxReviews = 100, desiredRetention = 0.85),
    )

    @PreviewTest
    @Preview(name = "90-empty-decks", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyDecks() {
        DynamicTheme(darkTheme = true) {
            val backStack = rememberNavBackStack<Route>(Route.Decks)
            TabbedPagerScaffold(
                backStack = backStack,
                tabs = listOf(
                    RouteTab(Route.Decks, stringResource(R.string.nav_decks)) { IconStyle() },
                    RouteTab(Route.Stats, stringResource(R.string.nav_stats)) { IconDashboard() },
                    RouteTab(Route.Settings, stringResource(R.string.nav_settings)) { IconSettings() },
                ),
            ) {
                DeckListScreen(
                    state = DeckListUiState(decks = emptyList(), hasLoaded = true),
                    actions = DeckListActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-empty-cards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91EmptyCards() {
        DynamicTheme(darkTheme = true) {
            NoteListScreen(
                state = NoteListUiState(
                    deckName = "Spanish Vocabulary",
                    notes = emptyList(),
                    hasLoaded = true,
                ),
                actions = NoteListActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-no-matching-cards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92NoMatchingCards() {
        DynamicTheme(darkTheme = true) {
            NoteListScreen(
                state = NoteListUiState(
                    deckName = "Spanish Vocabulary",
                    notes = noteSamples,
                    dueCount = 3,
                ),
                actions = NoteListActions.Noop,
                initialQuery = "quantum",
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-selection-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SelectionMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                NoteListScreen(
                    state = NoteListUiState(
                        deckName = "Spanish Vocabulary",
                        notes = noteSamples,
                        dueCount = 3,
                    ),
                    actions = NoteListActions.Noop,
                    initialSelectedIds = setOf(1L, 2L),
                )
                OverflowMenuPreview(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 64.dp, end = 8.dp),
                    labels = listOf(
                        stringResource(R.string.add_tag),
                        stringResource(R.string.remove_tag),
                        stringResource(R.string.unsuspend),
                        stringResource(R.string.reset_scheduling),
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-deck-menu-delete-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94DeckMenuDeleteSnackbar() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                NoteListScreen(
                    state = NoteListUiState(
                        deckName = "Spanish Vocabulary",
                        notes = noteSamples,
                        dueCount = 3,
                    ),
                    actions = NoteListActions.Noop,
                )
                OverflowMenuPreview(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 64.dp, end = 8.dp),
                    labels = listOf(
                        stringResource(R.string.custom_study),
                        stringResource(R.string.export_csv),
                    ),
                )
                SnackbarStack(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    entries = listOf(
                        stringResource(R.string.deleted) to stringResource(R.string.undo),
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-move-deck-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95MoveDeckEmpty() {
        DynamicTheme(darkTheme = true) {
            MoveDeckDialog(
                decks = emptyList(),
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-remove-tag-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96RemoveTagDialog() {
        DynamicTheme(darkTheme = true) {
            TagDialog(
                title = stringResource(R.string.remove_tag),
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-new-card-cloze", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97NewCardCloze() {
        DynamicTheme(darkTheme = true) {
            NoteEditScreen(
                state = NoteEditUiState(
                    initialNoteTypeId = 3,
                    initialDeckId = 1,
                    initialFieldValues = listOf("The capital of France is {{c1::Paris}}.", ""),
                    initialTags = "geography",
                    isNew = true,
                    noteTypes = listOf(
                        NoteTypeConfig(1, "Basic", listOf("Front", "Back")),
                        NoteTypeConfig(3, "Cloze", listOf("Text", "Back Extra")),
                    ),
                    decks = listOf(DeckOption(1, "Spanish Vocabulary")),
                ),
                actions = NoteEditActions.Noop,
                initialActiveField = 0,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-new-note-type", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98NewNoteType() {
        DynamicTheme(darkTheme = true) {
            NoteTypeEditScreen(
                state = NoteTypeEditUiState(
                    id = 0,
                    name = "Vocabulary",
                    fields = listOf("Term", "Definition"),
                    templates = listOf(TemplateDraft("Card 1", "{{Term}}", "{{Term}}<hr>{{Definition}}")),
                    isNew = true,
                ),
                actions = NoteTypeEditActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-review-type-answer", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ReviewTypeAnswer() {
        DynamicTheme(darkTheme = true) {
            ReviewScreen(
                state = ReviewUiState(
                    front = "la biblioteca",
                    back = "the library",
                    remaining = 12,
                    done = false,
                    newCount = 4,
                    learningCount = 2,
                    reviewCount = 6,
                    progress = 0.4f,
                    typeField = "Back",
                    typeAnswer = "the library",
                ),
                actions = ReviewActions.Noop,
                initialRevealed = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-review-done", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100ReviewDone() {
        DynamicTheme(darkTheme = true) {
            ReviewScreen(
                state = ReviewUiState(done = true),
                actions = ReviewActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-stats-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101StatsEmpty() {
        DynamicTheme(darkTheme = true) {
            StatsScreen(
                state = StatsUiState(
                    deckOptions = listOf(DeckOption(null, "All decks")),
                    totalReviews = 0,
                ),
                actions = StatsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-empty-bar-chart", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102EmptyBarChart() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.nav_stats),
                onNavigateBack = {},
            ) { paddingValues ->
                ReviewBarChart(
                    data = emptyList(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(paddingValues)
                        .padding(16.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-deck-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103DeckDetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                DeckDetailPlaceholder(onAddDeck = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "104-settings-presets", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104SettingsPresets() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state = SettingsUiState(
                    desiredRetention = 0.9,
                    newPerDay = 20,
                    maxReviews = 200,
                    reminderEnabled = true,
                    reminderHour = 20,
                    reminderMinute = 30,
                    presets = presetSamples,
                ),
                actions = SettingsActions.Noop,
                initialScrollPx = 2000,
            )
        }
    }

    @PreviewTest
    @Preview(name = "105-review-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105ReviewSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ReviewScreen(
                    state = ReviewUiState(
                        front = "la biblioteca",
                        back = "the library",
                        remaining = 12,
                        done = false,
                        newCount = 4,
                        learningCount = 2,
                        reviewCount = 6,
                        progress = 0.4f,
                    ),
                    actions = ReviewActions.Noop,
                    initialRevealed = false,
                )
                SnackbarStack(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 88.dp),
                    entries = listOf(
                        stringResource(R.string.leech_suspended) to null,
                        stringResource(R.string.tts_unavailable) to null,
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-deck-io-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106DeckIoSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                NoteListScreen(
                    state = NoteListUiState(
                        deckName = "Spanish Vocabulary",
                        notes = noteSamples,
                        dueCount = 3,
                    ),
                    actions = NoteListActions.Noop,
                )
                SnackbarStack(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    entries = listOf(
                        stringResource(R.string.import_failed) to null,
                        stringResource(R.string.export_failed) to null,
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "107-settings-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107SettingsSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                SettingsScreen(
                    state = SettingsUiState(
                        desiredRetention = 0.9,
                        newPerDay = 20,
                        maxReviews = 200,
                        presets = presetSamples,
                    ),
                    actions = SettingsActions.Noop,
                    initialScrollPx = 2000,
                )
                SnackbarStack(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    entries = listOf(
                        stringResource(R.string.preset_saved) to null,
                        stringResource(R.string.preset_applied) to null,
                        stringResource(R.string.optimize_fsrs_too_few, 42, 200) to null,
                        pluralStringResource(R.plurals.optimize_fsrs_done, 250, 250) to null,
                    ),
                )
            }
        }
    }

    @Composable
    private fun OverflowMenuPreview(
        labels: List<String>,
        modifier: Modifier = Modifier,
    ) {
        Surface(
            modifier = modifier.widthIn(min = 180.dp, max = 240.dp),
            shape = MaterialTheme.shapes.extraSmall,
            tonalElevation = 3.dp,
            shadowElevation = 3.dp,
        ) {
            Column(Modifier.padding(vertical = 8.dp)) {
                labels.forEach { label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {},
                    )
                }
            }
        }
    }

    @Composable
    private fun SnackbarStack(
        entries: List<Pair<String, String?>>,
        modifier: Modifier = Modifier,
    ) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            entries.forEach { (message, actionLabel) ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        if (actionLabel != null) {
                            TextButton(onClick = {}) {
                                Text(
                                    text = actionLabel,
                                    color = MaterialTheme.colorScheme.inversePrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
