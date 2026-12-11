package com.vayunmathur.setupwizard.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.setupwizard.platform.SetupIntents
import com.vayunmathur.setupwizard.platform.SetupUiState
import com.vayunmathur.setupwizard.platform.SetupViewModel

@Composable
internal fun WelcomeStep(
    viewModel: SetupViewModel,
    state: SetupUiState,
    onOpen: (Intent) -> Unit,
    onNextOemUnlock: () -> Unit,
    onNext: () -> Unit,
    onOpenLanguagePicker: () -> Unit = {},
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.onEnterWelcome() }
    val canCall =
        remember(context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_CALLING)
            } else {
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
            }
        }
    WelcomeScreen(
        state = state,
        onAccessibility = { onOpen(SetupIntents.accessibilitySettings()) },
        onEmergencyCall =
            if (canCall) {
                { onOpen(viewModel.system.emergencyDialerIntent()) }
            } else {
                null
            },
        onNext = {
            if (viewModel.welcomeLeadsToBootloaderWarning()) onNextOemUnlock() else onNext()
        },
        onOpenLanguagePicker = onOpenLanguagePicker,
    )
}
