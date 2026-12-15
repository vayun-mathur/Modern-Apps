package com.vayunmathur.setupwizard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.setupwizard.R
import com.vayunmathur.setupwizard.platform.OEM_UNLOCK_ACK_SECONDS
import com.vayunmathur.setupwizard.platform.SetupUiState

/** Phone-shaped viewport matching [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Clearance above [com.vayunmathur.library.ui.SetupScaffold]'s footer buttons for error snackbars. */
private val SNACKBAR_FOOTER_CLEARANCE = 88.dp

/**
 * Non-store screenshot previews (`group = "translate"`) for `:setupwizard` so every
 * remaining UI string has an exact red-box capture in
 * `metadata_data/photos/setupwizard/strings.json` without cluttering store listings.
 */
class TranslatePreviews {
    private val fixtureState =
        SetupUiState(
            isPrimaryUser = true,
            language = "English (United States)",
            locationEnabled = true,
            wifiScanningEnabled = true,
            bootloaderAckSeconds = 0,
        )

    @PreviewTest
    @Preview(name = "90-welcome-profile", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90WelcomeProfile() {
        DynamicTheme(darkTheme = true) {
            WelcomeScreen(
                state = fixtureState.copy(isPrimaryUser = false),
                onAccessibility = {},
                onEmergencyCall = {},
                onNext = {},
                onOpenLanguagePicker = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-oem-unlock-countdown", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91OemUnlockCountdown() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(message = stringResource(R.string.reboot_to_bootloader_failed)) {
                OemUnlockScreen(
                    state =
                        fixtureState.copy(
                            bootloaderUnlocked = true,
                            bootloaderAckSeconds = OEM_UNLOCK_ACK_SECONDS,
                        ),
                    onStartAckTimer = {},
                    onRebootToBootloader = {},
                    onContinue = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-migration-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92MigrationUnavailable() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(message = stringResource(R.string.restore_unavailable)) {
                MigrationScreen(
                    onRestore = {},
                    onSkip = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-gestures-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93GesturesUnavailable() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(message = stringResource(R.string.gesture_tutorial_unavailable)) {
                GesturesScreen(
                    onTryIt = {},
                    onSkip = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-finish-profile", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94FinishProfile() {
        DynamicTheme(darkTheme = true) {
            FinishScreen(
                state = fixtureState.copy(isPrimaryUser = false),
                onFinish = {},
            )
        }
    }

    @Composable
    private fun ScreenWithSnackbar(
        message: String,
        content: @Composable () -> Unit,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
            Snackbar(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = Spacing.md, end = Spacing.md, bottom = SNACKBAR_FOOTER_CLEARANCE),
            ) {
                Text(message)
            }
        }
    }
}
