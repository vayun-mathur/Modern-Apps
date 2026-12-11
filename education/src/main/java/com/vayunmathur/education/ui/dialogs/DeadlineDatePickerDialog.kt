package com.vayunmathur.education.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.education.Route
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.library.ui.DatePicker
import com.vayunmathur.library.ui.DatePickerDialog
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberDatePickerState
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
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

/** Route entry binding [EducationViewModel] and [backStack] to [DeadlineDatePickerDialog]. */
@Composable
internal fun UnitDeadlineDatePickerDialog(
    backStack: NavBackStack<Route>,
    viewModel: EducationViewModel,
    unitId: String,
) {
    val existingMillis =
        viewModel
            .deadlineFor(ModuleType.UNIT, unitId)
            ?.dueEpochDay
            ?.let { day ->
                runCatching {
                    LocalDate
                        .fromEpochDays(day)
                        .atStartOfDayIn(TimeZone.UTC)
                        .toEpochMilliseconds()
                }.getOrNull()
            }
    DeadlineDatePickerDialog(
        initialDateMillis = existingMillis,
        onConfirm = { ms ->
            val day =
                Instant
                    .fromEpochMilliseconds(ms)
                    .toLocalDateTime(TimeZone.UTC)
                    .date
                    .toEpochDays()
            viewModel.setDeadline(ModuleType.UNIT, unitId, day)
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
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
