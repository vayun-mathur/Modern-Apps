package com.vayunmathur.games.unblockjam.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.games.unblockjam.R
import com.vayunmathur.games.unblockjam.platform.SettingsActions
import com.vayunmathur.games.unblockjam.platform.SettingsUiState
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.DailyReminderSettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Daily reminder dialog, ViewModel-free so a preview or unit test can render it. */
@Composable
fun DailyReminderDialog(
    state: SettingsUiState,
    actions: SettingsActions,
    onDismiss: () -> Unit,
) {
    val dialogTitle = stringResource(R.string.daily_reminder_title)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { paneTitle = dialogTitle },
        title = { Text(dialogTitle) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                DailyReminderSettingsSection(
                    enabled = state.reminderEnabled,
                    hour = state.reminderHour,
                    minute = state.reminderMinute,
                    onEnabledChange = { actions.setReminderEnabled(it) },
                    onTimeChange = { hour, minute -> actions.setReminderTime(hour, minute) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.done))
            }
        },
    )
}
