package com.vayunmathur.education.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.DatePicker
import com.vayunmathur.library.ui.DatePickerDialog
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberDatePickerState
import com.vayunmathur.library.ui.R as UiR

/**
 * Deadline date-picker dialog for one unit (`Route.DeadlineDatePickerDialog`):
 * the route entry supplies the confirm/dismiss callbacks, and the picked
 * date is reported as epoch milliseconds for the caller to convert.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeadlineDatePickerDialog(
    initialDateMillis: Long? = null,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    DeadlineDatePickerContent(
        initialDateMillis = initialDateMillis,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** Stateless deadline picker content: previews pass a fixed initial date. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeadlineDatePickerContent(
    initialDateMillis: Long?,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberDatePickerState(initialDateMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let(onConfirm) },
            ) { Text(stringResource(UiR.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
    ) {
        DatePicker(state)
    }
}
