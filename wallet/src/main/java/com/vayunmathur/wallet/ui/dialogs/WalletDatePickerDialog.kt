package com.vayunmathur.wallet.ui.dialogs

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.DatePicker
import com.vayunmathur.library.ui.DatePickerDialog
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberDatePickerState
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IdentityRules
import java.time.Instant
import java.time.ZoneOffset

/**
 * Dialog route (`Route.WalletDatePickerDialog`, `DialogPage()`) presenting Material 3's
 * [DatePickerDialog] and returning a clean ISO `YYYY-MM-DD` string (or empty string on Clear).
 */
@Composable
fun WalletDatePickerDialog(
    initialIsoDate: String,
    allowClear: Boolean,
    onSelectIsoDate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialMs =
        IdentityRules
            .parseLocalDateOrNull(initialIsoDate)
            ?.atStartOfDay(ZoneOffset.UTC)
            ?.toInstant()
            ?.toEpochMilli()
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMs)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val ms = state.selectedDateMillis ?: return@TextButton
                    val iso =
                        Instant
                            .ofEpochMilli(ms)
                            .atOffset(ZoneOffset.UTC)
                            .toLocalDate()
                            .toString()
                    onSelectIsoDate(iso)
                },
                enabled = state.selectedDateMillis != null,
            ) {
                Text(stringResource(R.string.wallet_dialog_ok))
            }
        },
        dismissButton = {
            Row {
                if (allowClear) {
                    TextButton(onClick = { onSelectIsoDate("") }) {
                        Text(stringResource(R.string.wallet_dialog_clear))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.pass_cancel))
                }
            }
        },
    ) {
        DatePicker(state = state)
    }
}
