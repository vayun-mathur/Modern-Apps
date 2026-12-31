package com.vayunmathur.camera.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.camera.R
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow

/** Settings section toggling the offline open-palm 3-second selfie countdown. */
@Composable
internal fun CameraPalmGestureSettings(
    palmGestureEnabled: Boolean,
    onPalmGestureEnabledChange: (Boolean) -> Unit,
) {
    SettingsSection(title = stringResource(R.string.settings_palm_gesture)) {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_palm_gesture_description),
            checked = palmGestureEnabled,
            onCheckedChange = onPalmGestureEnabledChange,
        )
    }
}
