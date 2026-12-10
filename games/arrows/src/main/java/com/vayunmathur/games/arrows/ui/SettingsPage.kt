package com.vayunmathur.games.arrows.ui

import android.Manifest
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.vayunmathur.games.arrows.platform.ArrowsViewModel
import com.vayunmathur.games.arrows.platform.SettingsActions
import com.vayunmathur.games.arrows.platform.SettingsUiState
import com.vayunmathur.library.ui.rememberPermissionRequest

/** Binds [ArrowsViewModel] to the stateless [SettingsScreen]. */
@Composable
fun SettingsPage(
    viewModel: ArrowsViewModel,
    onBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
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
    val actions =
        remember(viewModel, requestNotifications) {
            object : SettingsActions {
                override fun setShowRoutes(enabled: Boolean) = viewModel.setShowRoutes(enabled)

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
            }
        }

    SettingsScreen(
        state =
            SettingsUiState(
                showRoutes = uiState.showRoutes,
                reminderEnabled = reminderEnabled,
                reminderHour = (reminderMinutes / 60).toInt(),
                reminderMinute = (reminderMinutes % 60).toInt(),
            ),
        actions = actions,
        onBack = onBack,
    )
}
