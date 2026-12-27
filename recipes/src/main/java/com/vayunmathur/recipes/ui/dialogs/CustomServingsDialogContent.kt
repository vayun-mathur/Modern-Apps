package com.vayunmathur.recipes.ui.dialogs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.IngredientScaler

/** Dialog letting the user specify a custom serving count for scaling a recipe. */
@Composable
fun CustomServingsDialogContent(
    currentServings: Double,
    onApply: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by rememberSaveable(currentServings) {
        mutableStateOf(IngredientScaler.formatQuantity(currentServings))
    }
    val parsed = input.trim().toDoubleOrNull()
    val valid = parsed != null && parsed.isFinite() && parsed > 0.0 && parsed <= 100.0

    fun submit() {
        val value = parsed
        if (value != null && value.isFinite() && value > 0.0 && value <= 100.0) {
            onApply(value)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_custom_servings_title)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.field_servings)) },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(enabled = valid, onClick = { submit() }) {
                Text(stringResource(R.string.dialog_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
