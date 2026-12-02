package com.vayunmathur.screentime.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.ui.formatMinutes

/** Timer choices for `Route.AppTimerPickerDialog`, stateless for previews/tests. */
@Composable
fun AppTimerPickerDialog(title: String, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            SettingsSection {
                SettingsRow(
                    title = stringResource(R.string.timer_none),
                    onClick = { onPick(null) },
                )
                for (minutes in TIMER_CHOICES) {
                    SettingsRow(
                        title = formatMinutes(minutes.toLong()),
                        onClick = { onPick(minutes) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private val TIMER_CHOICES = listOf(15, 30, 45, 60, 90, 120, 180, 240)
