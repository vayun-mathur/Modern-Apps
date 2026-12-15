package com.vayunmathur.calendar.ui.dialogs
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDeleteCalendarDialog(viewModel: CalendarViewModel, backStack: NavBackStack<Route>, calendarId: Long) {
    val calendars by viewModel.calendars.collectAsStateWithLifecycle()
    val cal = calendars.find { it.id == calendarId }
    if (cal == null || !cal.canModify) {
        LaunchedEffect(calendarId, cal?.canModify) { backStack.pop() }
        return
    }
    SettingsDeleteCalendarDialogContent(
        displayName = cal.displayName,
        onConfirm = { viewModel.deleteCalendar(calendarId) },
        onDismiss = { backStack.pop() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDeleteCalendarDialogContent(
    displayName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.delete_calendar),
        message = if (displayName.isBlank()) {
            stringResource(R.string.delete_calendar_confirm)
        } else {
            stringResource(R.string.delete_calendar_name_confirm, displayName)
        },
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
