package com.vayunmathur.parentalcontrols.ui.dialogs

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.library.ui.R as UiR

/** Budget choices for `Route.DailyLimitPickerDialog`, stateless for previews/tests. */
@Composable
fun DailyLimitPickerDialog(
    onPick: (Int?) -> Unit,
    onDismiss: () -> Unit,
    currentMinutes: Int? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.daily_budget),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            SettingsSection(modifier = Modifier.verticalScroll(rememberScrollState())) {
                SettingsRow(
                    title = stringResource(R.string.limits_none),
                    trailingContent = if (currentMinutes == null) ({ IconCheck() }) else null,
                    onClick = { onPick(null) },
                    modifier =
                        Modifier.semantics {
                            selected = currentMinutes == null
                            role = Role.RadioButton
                        },
                )
                for (minutes in DAILY_CHOICES) {
                    val isSelected = currentMinutes == minutes
                    SettingsRow(
                        title = formatDailyLimit(minutes),
                        trailingContent = if (isSelected) ({ IconCheck() }) else null,
                        onClick = { onPick(minutes) },
                        modifier =
                            Modifier.semantics {
                                selected = isSelected
                                role = Role.RadioButton
                            },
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
