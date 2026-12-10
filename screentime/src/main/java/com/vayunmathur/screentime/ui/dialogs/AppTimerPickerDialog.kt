package com.vayunmathur.screentime.ui.dialogs

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.ui.formatMinutes

/** Fixed timer choices offered for one app. */
internal val TIMER_CHOICES = listOf(15, 30, 45, 60, 90, 120, 180, 240)

/**
 * Stateless per-app timer picker for the AppDetails route's dialog
 * destination: picking a choice (or No timer) delivers it through
 * [onPick]; the host applies it and pops.
 */
@Composable
fun AppTimerPickerDialog(
    title: String,
    onPick: (Int?) -> Unit,
    onDismiss: () -> Unit,
    selectedMinutes: Int? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            SettingsSection(modifier = Modifier.verticalScroll(rememberScrollState())) {
                SettingsRow(
                    title = stringResource(R.string.timer_none),
                    trailingContent = if (selectedMinutes == null) {
                        { IconCheck() }
                    } else {
                        null
                    },
                    onClick = { onPick(null) },
                )
                for (minutes in TIMER_CHOICES) {
                    SettingsRow(
                        title = formatMinutes(minutes.toLong()),
                        trailingContent = if (selectedMinutes == minutes) {
                            { IconCheck() }
                        } else {
                            null
                        },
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
