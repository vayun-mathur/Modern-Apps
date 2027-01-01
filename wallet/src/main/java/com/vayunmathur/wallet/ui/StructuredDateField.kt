package com.vayunmathur.wallet.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R

/**
 * Strictly structured read-only date input field that launches Material 3
 * `Route.WalletDatePickerDialog` — eliminates raw free-text date entry.
 */
@Composable
fun StructuredDateField(
    label: String,
    isoDate: String,
    onPickDate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val display = isoDate.ifBlank { stringResource(R.string.wallet_date_not_set) }
    Box(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = display,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = {
                IconButton(onClick = onPickDate) { IconCalendar() }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .clickable(onClick = onPickDate),
        )
    }
}
