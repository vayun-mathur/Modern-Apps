package com.vayunmathur.games.pipes.ui

import android.Manifest
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.games.pipes.Route
import com.vayunmathur.games.pipes.platform.PipesViewModel
import com.vayunmathur.games.pipes.platform.SettingsActions
import com.vayunmathur.games.pipes.platform.SettingsUiState
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack

/** Binds [PipesViewModel] to the stateless [SettingsScreen]. */
@Composable
fun SettingsPage(
    backStack: NavBackStack<Route>,
    viewModel: PipesViewModel,
) {
    val colorblind by viewModel.colorblind.collectAsState()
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

    SettingsScreen(
        state =
            SettingsUiState(
                colorblind = colorblind,
                reminderEnabled = reminderEnabled,
                reminderHour = (reminderMinutes / 60).toInt(),
                reminderMinute = (reminderMinutes % 60).toInt(),
            ),
        actions =
            object : SettingsActions {
                override fun setColorblind(enabled: Boolean) = viewModel.setColorblind(enabled)

                override fun setReminderEnabled(enabled: Boolean) {
                    // Asked for lazily, on opt-in only, so the screen never blocks on a prompt.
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
        onBack = { backStack.pop() },
    )
}
