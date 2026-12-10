package com.vayunmathur.games.wordmaker.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.games.wordmaker.data.WheelSpacing
import com.vayunmathur.games.wordmaker.platform.SettingsActions
import com.vayunmathur.games.wordmaker.platform.SettingsUiState
import com.vayunmathur.games.wordmaker.platform.WordMakerViewModel
import com.vayunmathur.library.ui.rememberPermissionRequest

/** Binds [WordMakerViewModel] to the stateless [SettingsScreen]. */
@Composable
fun SettingsPage(viewModel: WordMakerViewModel, onBack: () -> Unit) {
    val tapToSpellPreference by viewModel.tapToSpellPreference.collectAsState()
    // The switch shows the mode actually in effect (a running screen reader turns
    // tap-to-spell on by itself); flipping it writes an explicit setting, which
    // then overrides the automatic behaviour in effectiveTapToSpell.
    val tapToSpell = effectiveTapToSpell(tapToSpellPreference, rememberScreenReaderEnabled())
    val wheelSpacing by viewModel.wheelSpacing.collectAsState()
    val reminderEnabled by viewModel.reminderEnabled.collectAsState()
    val reminderMinutes by viewModel.reminderMinutesOfDay.collectAsState()

    // Literal, not the Manifest permission field: that field is API 33+, and referencing
    // it here trips InlinedApi on minSdk 31 even though the request is only fired on TIRAMISU+
    // (see setReminderEnabled below). The permission string itself is stable.
    val requestNotifications = rememberPermissionRequest("android.permission.POST_NOTIFICATIONS")

    SettingsScreen(
        state = SettingsUiState(
            tapToSpell = tapToSpell,
            wheelSpacing = wheelSpacing,
            reminderEnabled = reminderEnabled,
            reminderHour = (reminderMinutes / 60).toInt(),
            reminderMinute = (reminderMinutes % 60).toInt(),
        ),
        actions = object : SettingsActions {
            override fun setTapToSpell(enabled: Boolean) = viewModel.setTapToSpell(enabled)

            override fun setWheelSpacing(spacing: WheelSpacing) = viewModel.setWheelSpacing(spacing)

            override fun setReminderEnabled(enabled: Boolean) {
                // Asked for lazily, on opt-in only, so the screen never blocks on a prompt.
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestNotifications()
                }
                viewModel.setReminderEnabled(enabled)
            }

            override fun setReminderTime(hour: Int, minute: Int) =
                viewModel.setReminderTime(hour, minute)
        },
        onBack = onBack,
    )
}
