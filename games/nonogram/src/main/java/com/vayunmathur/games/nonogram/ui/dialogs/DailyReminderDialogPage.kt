package com.vayunmathur.games.nonogram.ui.dialogs

import android.Manifest
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.games.nonogram.platform.NonogramViewModel
import com.vayunmathur.games.nonogram.platform.SettingsActions
import com.vayunmathur.games.nonogram.platform.SettingsUiState
import com.vayunmathur.library.ui.rememberPermissionRequest

/** Binds [NonogramViewModel] to the stateless [DailyReminderDialog]. */
@Composable
fun DailyReminderDialogPage(
    viewModel: NonogramViewModel,
    onDismiss: () -> Unit,
) {
    val reminderEnabled by viewModel.reminderEnabled.collectAsState()
    val reminderMinutes by viewModel.reminderMinutesOfDay.collectAsState()
    // POST_NOTIFICATIONS is a String constant inlined at compile time, so referencing
    // it below API 33 is safe; it is only requested on API 33+ (see setReminderEnabled).
    val notificationPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            ""
        }
    val requestNotifications = rememberPermissionRequest(notificationPermission)

    DailyReminderDialog(
        state =
            SettingsUiState(
                reminderEnabled = reminderEnabled,
                reminderHour = (reminderMinutes / 60).toInt(),
                reminderMinute = (reminderMinutes % 60).toInt(),
            ),
        actions =
            object : SettingsActions {
                override fun setReminderEnabled(enabled: Boolean) {
                    // Asked for lazily, on opt-in only, so the dialog never blocks on a prompt.
                    if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        requestNotifications()
                    }
                    viewModel.setReminderEnabled(enabled)
                }

                override fun setReminderTime(
                    hour: Int,
                    minute: Int,
                ) = viewModel.setReminderTime(hour, minute)
            },
        onDismiss = onDismiss,
    )
}
