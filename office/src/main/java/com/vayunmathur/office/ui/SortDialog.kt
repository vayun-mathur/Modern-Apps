package com.vayunmathur.office.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.office.R

@Composable
fun SortDialog(maxCols: Int, onSort: (colIndex: Int, ascending: Boolean) -> Unit, onDismiss: () -> Unit) {
    val maxIdx = maxOf(0, maxCols - 1)
    var col by rememberSaveable(maxCols) { mutableStateOf("0") }
    var ascending by rememberSaveable(maxCols) { mutableStateOf(true) }
    fun submit() {
        val c = col.trim().toIntOrNull()?.coerceIn(0, maxIdx) ?: 0
        onSort(c, ascending)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sort_rows)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextField(
                    value = col,
                    onValueChange = { col = it },
                    label = { Text(stringResource(R.string.column_index_0, maxIdx)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.order), modifier = Modifier.weight(1f))
                    TextButton(onClick = { ascending = !ascending }) {
                        Text(if (ascending) "A→Z ↑" else "Z→A ↓")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::submit) { Text(stringResource(R.string.sort)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}
