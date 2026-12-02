package com.vayunmathur.flashcards.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.data.Deck
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.addDeckImpl
import com.vayunmathur.flashcards.platform.addTagImpl
import com.vayunmathur.flashcards.platform.deleteDeckImpl
import com.vayunmathur.flashcards.platform.deleteNoteTypeImpl
import com.vayunmathur.flashcards.platform.moveNotesImpl
import com.vayunmathur.flashcards.platform.removeTagImpl
import com.vayunmathur.flashcards.platform.resetSchedulingForNotesImpl
import com.vayunmathur.flashcards.platform.saveDeckPresetImpl
import com.vayunmathur.flashcards.platform.setReminderTimeImpl
import com.vayunmathur.flashcards.ui.dialogs.AddDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.CustomStudyDialog
import com.vayunmathur.flashcards.ui.dialogs.DeleteDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.DeleteNoteTypeDialog
import com.vayunmathur.flashcards.ui.dialogs.MoveDeckDialog
import com.vayunmathur.flashcards.ui.dialogs.PresetNameDialog
import com.vayunmathur.flashcards.ui.dialogs.ReminderTimeDialog
import com.vayunmathur.flashcards.ui.dialogs.ResetSchedulingDialog
import com.vayunmathur.flashcards.ui.dialogs.TagDialog
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack

/**
 * Dialog destinations for flashcards: every dialog is a [Route] with
 * `DialogPage()` metadata, its selection in the route arguments, never
 * `show…`/`pending…` state in the screen that asked. The entry performs
 * the action and pops; the content under `ui/dialogs/` is stateless
 * apart from dialog-local input fields.
 */
fun EntryProviderScope<Route>.dialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: FlashcardsViewModel,
) {
    entry<Route.AddDeckDialog>(metadata = DialogPage()) {
        AddDeckDialog(
            onAdd = { viewModel.addDeckImpl(it) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.DeleteDeckDialog>(metadata = DialogPage()) { route ->
        DeleteDeckDialog(
            deckName = route.deckName,
            onConfirm = { viewModel.deleteDeckImpl(Deck(id = route.deckId, name = route.deckName)) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.CustomStudyDialog>(metadata = DialogPage()) { route ->
        CustomStudyDialog(
            onStart = { params ->
                backStack.pop()
                backStack.add(
                    Route.Review(
                        deckId = route.deckId,
                        mode = params.mode.ordinal,
                        count = params.count,
                        daysAhead = params.daysAhead,
                        tags = route.tags,
                    ),
                )
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.MoveNotesDialog>(metadata = DialogPage()) { route ->
        MoveNotesDialogHost(backStack, viewModel, route)
    }
    entry<Route.TagDialog>(metadata = DialogPage()) { route ->
        TagDialog(
            title = stringResource(if (route.addTag) R.string.add_tag else R.string.remove_tag),
            onConfirm = { tag ->
                if (route.addTag) {
                    viewModel.addTagImpl(route.noteIds, tag)
                } else {
                    viewModel.removeTagImpl(route.noteIds, tag)
                }
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ResetSchedulingDialog>(metadata = DialogPage()) { route ->
        ResetSchedulingDialog(
            onConfirm = { viewModel.resetSchedulingForNotesImpl(route.noteIds) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.DeleteNoteTypeDialog>(metadata = DialogPage()) { route ->
        DeleteNoteTypeDialog(
            name = route.name,
            noteCount = route.noteCount,
            onConfirm = { viewModel.deleteNoteTypeImpl(route.noteTypeId) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.PresetNameDialog>(metadata = DialogPage()) {
        PresetNameDialog(
            onConfirm = { name ->
                viewModel.saveDeckPresetImpl(name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ReminderTimeDialog>(metadata = DialogPage()) { route ->
        ReminderTimeDialog(
            initialHour = route.initialHour,
            initialMinute = route.initialMinute,
            onConfirm = { hour, minute ->
                viewModel.setReminderTimeImpl(hour, minute)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
}

/** Move-notes host: the deck targets come from the ViewModel, the note ids from the route. */
@Composable
private fun MoveNotesDialogHost(
    backStack: NavBackStack<Route>,
    viewModel: FlashcardsViewModel,
    route: Route.MoveNotesDialog,
) {
    val decks by viewModel.decks.collectAsStateWithLifecycle()
    MoveDeckDialog(
        decks = decks.filter { it.id != route.deckId }.map { DeckOption(it.id, it.name) },
        onPick = { deckId ->
            viewModel.moveNotesImpl(route.noteIds, deckId)
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}
