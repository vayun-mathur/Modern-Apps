package com.vayunmathur.calendar.ui.dialogs
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.TextInputDialog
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
fun SettingsRenameCalendarDialog(viewModel: CalendarViewModel, backStack: NavBackStack<Route>, calendarId: Long) {
    val calendars by viewModel.calendars.collectAsStateWithLifecycle()
    val cal = calendars.find { it.id == calendarId }
    if (cal == null || !cal.canModify) {
        LaunchedEffect(calendarId, cal?.canModify) { backStack.pop() }
        return
    }

    TextInputDialog(
        title = stringResource(R.string.rename_calendar),
        initialValue = cal.displayName,
        label = stringResource(R.string.new_name),
        confirmLabel = stringResource(UiR.string.rename),
        dismissLabel = stringResource(UiR.string.cancel),
        confirmEnabled = { it.isNotBlank() },
        onConfirm = { viewModel.renameCalendar(calendarId, it.trim()) },
        onDismiss = { backStack.pop() },
    )
}
