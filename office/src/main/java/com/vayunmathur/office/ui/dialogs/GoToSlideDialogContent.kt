package com.vayunmathur.office.ui.dialogs

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.office.R

/** Stateless go-to-slide picker; [onGo] receives the zero-based slide index. */
@Composable
fun GoToSlideDialogContent(total: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    var input by rememberSaveable(total) { mutableStateOf("") }
    val slideNum = input.trim().toIntOrNull()?.takeIf { it in 1..total }
    fun submit() {
        slideNum?.let { onGo(it - 1); onDismiss() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.go_to_slide)) },
        text = {
            TextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.slide_number_1, total)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
            )
        },
        confirmButton = {
            TextButton(enabled = slideNum != null, onClick = ::submit) { Text(stringResource(R.string.go)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}
