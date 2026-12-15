package com.vayunmathur.calendar.ui.dialogs
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.vayunmathur.calendar.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.Route
import com.vayunmathur.library.util.LocalNavResultRegistry
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarPickerDialog(backStack: NavBackStack<Route>, resultKey: String) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()
    val vm: CalendarViewModel = viewModel()
    val calendars = vm.calendars.collectAsStateWithLifecycle().value

    CalendarPickerDialogContent(
        calendars = calendars,
        onSelect = { calId ->
            // Per-event pick only: must not rewrite the stored default
            // calendar as a side-effect (the default is applied when
            // creating a new event, not when choosing one for this edit).
            scope.launch { registry.dispatchResult(resultKey, calId) }
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarPickerDialogContent(
    calendars: List<com.vayunmathur.calendar.data.Calendar>,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    // group calendars by accountName and filter editable ones (canModify)
    val editable = calendars.filter { it.canModify }
    val localAccountLabel = stringResource(com.vayunmathur.calendar.R.string.local_account)
    val grouped = editable.groupBy { it.accountName.ifEmpty { localAccountLabel } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(com.vayunmathur.calendar.R.string.choose_calendar)) },
        text = {
            if (editable.isEmpty()) {
                Text(stringResource(com.vayunmathur.calendar.R.string.no_editable_calendars))
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    grouped.forEach { (account, list) ->
                        item {
                            Text(
                                account,
                                modifier = Modifier.padding(8.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        items(list, key = { it.id }) { cal ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(cal.id) }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .background(Color(cal.color)),
                                )
                                Text(
                                    cal.displayName,
                                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

