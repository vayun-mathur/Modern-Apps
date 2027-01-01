package com.vayunmathur.notes.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.domain.parseJournalIsoOrNull
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.ui.JOURNAL_GOTO_DATE_RESULT_KEY
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * Route binder for `Route.JournalDatePickerDialog`: resolves the route's ISO dates,
 * supplies saved journal dates from [notesViewModel], and dispatches the chosen date
 * back to `JournalPage` via [LocalNavResultRegistry].
 */
@Composable
fun JournalDatePickerDialogPage(
    backStack: NavBackStack<Route>,
    notesViewModel: NotesViewModel,
    route: Route.JournalDatePickerDialog,
) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()
    val entryDates by notesViewModel.journalDates.collectAsStateWithLifecycle()
    val fallbackToday = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }
    val maxDate =
        remember(route.maxDateIso, fallbackToday) {
            parseJournalIsoOrNull(route.maxDateIso) ?: fallbackToday
        }
    val initialDate =
        remember(route.initialDateIso, maxDate) {
            parseJournalIsoOrNull(route.initialDateIso) ?: maxDate
        }

    JournalDatePickerDialog(
        initialDate = initialDate,
        maxDate = maxDate,
        entryDates = entryDates,
        onSelectDate = { picked ->
            scope.launch { registry.dispatchResult(JOURNAL_GOTO_DATE_RESULT_KEY, picked) }
            backStack.pop()
        },
        onDismiss = backStack::pop,
    )
}
