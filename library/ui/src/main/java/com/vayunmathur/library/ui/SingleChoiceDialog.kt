package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The pick-one-of-a-list dialog: a title, one [SettingsRadioRow] per option,
 * and a close button.
 *
 * Selecting an option reports it through [onSelect] and dismisses, which is
 * what every hand-rolled copy of this dialog did. Options with a second line
 * (a description, a URL) pass it through [supportingLabel]. For a destructive
 * yes/no question use [ConfirmDialog]; for free text use [TextInputDialog].
 */
@Composable
fun <T> SingleChoiceDialog(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    supportingLabel: ((T) -> String?)? = null,
    dismissLabel: String? = null,
) {
    val closeLabel = dismissLabel ?: stringResource(R.string.close)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { paneTitle = title },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                options.forEach { option ->
                    SettingsRadioRow(
                        label = label(option),
                        supportingText = supportingLabel?.invoke(option),
                        selected = option == selected,
                        onSelect = {
                            onSelect(option)
                            onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(closeLabel) }
        },
    )
}
