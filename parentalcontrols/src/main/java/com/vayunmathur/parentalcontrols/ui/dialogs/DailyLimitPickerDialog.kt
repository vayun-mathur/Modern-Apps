package com.vayunmathur.parentalcontrols.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.parentalcontrols.R

/** Budget choices for `Route.DailyLimitPickerDialog`, stateless for previews/tests. */
@Composable
fun DailyLimitPickerDialog(onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.daily_budget)) },
        text = {
            SettingsSection {
                SettingsRow(
                    title = stringResource(R.string.limits_none),
                    onClick = { onPick(null) },
                )
                for (minutes in DAILY_CHOICES) {
                    SettingsRow(
                        title = formatDailyLimit(minutes),
                        onClick = { onPick(minutes) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}

/** Generous steps for a whole-device budget; per-app caps use the finer scale. */
private val DAILY_CHOICES = listOf(60, 120, 180, 240, 300, 360, 480)

/** "45 min" / "2 h" / "2 h 30 min" for a daily budget in [minutes]. */
internal fun formatDailyLimit(minutes: Int): String =
    if (minutes < 60) {
        "$minutes min"
    } else {
        val hours = minutes / 60
        val rest = minutes % 60
        if (rest == 0) "$hours h" else "$hours h $rest min"
    }
