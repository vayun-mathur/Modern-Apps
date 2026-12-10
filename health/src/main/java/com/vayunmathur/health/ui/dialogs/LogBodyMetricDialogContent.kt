package com.vayunmathur.health.ui.dialogs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.vayunmathur.health.R
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/** Stateless body-metric logging dialog: a value field for [config] reporting the entered value. */
@Composable
fun LogBodyMetricDialogContent(
    config: HealthMetricConfig,
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val parsed = value.trim().toDoubleOrNull()
    val isValid = parsed != null && parsed.isFinite() && parsed > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.log_body_metric, stringResource(config.titleRes))) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(stringResource(config.titleRes)) },
                suffix = { Text(config.unit) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (isValid && parsed != null) onConfirm(parsed) },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = { if (parsed != null) onConfirm(parsed) },
            ) { Text(stringResource(UiR.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}
