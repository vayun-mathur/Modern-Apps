package com.vayunmathur.updater.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.updater.R
import com.vayunmathur.updater.platform.UpdaterUiState

/** Phone-shaped, roughly 1080x2340 at xxhdpi — matches [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store screenshot previews (`group = "translate"`) for `:updater` so every
 * UI string has a red-box capture in `metadata_data/photos/updater/strings.json`
 * without cluttering the F-Droid store listing.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-unknown-build", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90UnknownBuild() {
        DynamicTheme(darkTheme = true) {
            UpdaterScreen(
                state =
                    UpdaterUiState(
                        currentBuild = "",
                        autoInstall = true,
                        meteredAllowed = false,
                    ),
                onCheckNow = {},
                onAutoInstallChanged = {},
                onMeteredAllowedChanged = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-save-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SavePreferencesError() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                UpdaterScreen(
                    state =
                        UpdaterUiState(
                            currentBuild = "v3.2.1-maos",
                            lastCheckedMillis = 1_786_500_000_000L,
                            autoInstall = true,
                            meteredAllowed = false,
                        ),
                    onCheckNow = {},
                    onAutoInstallChanged = {},
                    onMeteredAllowedChanged = {},
                )
                Surface(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 24.dp),
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 6.dp,
                ) {
                    Text(
                        text = stringResource(R.string.error_save_preferences),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}
