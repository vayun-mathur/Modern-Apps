package com.vayunmathur.parentalcontrols.ui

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
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.platform.Enforcer
import com.vayunmathur.parentalcontrols.platform.SupervisionUiState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-only screenshot captures (`group = "translate"`) covering non-store UI states
 * (defaults, empty/loading lists, PIN errors, all restriction lock reasons, two-pane detail
 * placeholders, and error snackbars) so every translatable UI string carries an exact red-box
 * entry in `metadata_data/photos/parentalcontrols/strings.json` without cluttering store listings.
 */
class TranslatePreviews {

    private val noDashboardActions = DashboardActions(
        onSetControls = {},
        onOpenDailyLimit = {},
        onOpenAppLimits = {},
        onOpenBedtime = {},
        onOpenDowntime = {},
        onOpenSchoolTime = {},
        onOpenWebFilters = {},
        onOpenPin = {},
    )

    @PreviewTest
    @Preview(name = "90-dashboard-defaults", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90DashboardDefaults() {
        DynamicTheme(darkTheme = true) {
            DashboardScreen(
                state = SupervisionUiState(
                    controlsEnabled = true,
                    enforcementAvailable = true,
                    dailyLimitMinutes = null,
                    apps = emptyList(),
                    loading = false,
                ),
                actions = noDashboardActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-app-limits-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91AppLimitsLoading() {
        DynamicTheme(darkTheme = true) {
            AppLimitsScreen(
                state = SupervisionUiState(
                    apps = emptyList(),
                    loading = true,
                ),
                actions = AppLimitsActions(onLimitChange = { _, _ -> }),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-app-limits-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92AppLimitsEmpty() {
        DynamicTheme(darkTheme = true) {
            AppLimitsScreen(
                state = SupervisionUiState(
                    apps = emptyList(),
                    loading = false,
                ),
                actions = AppLimitsActions(onLimitChange = { _, _ -> }),
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-pin-gate-wrong", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93PinGateWrong() {
        DynamicTheme(darkTheme = true) {
            PinGateScreen(
                error = stringResource(R.string.pin_wrong),
                lockedOut = false,
                actions = PinGateActions(
                    onVerify = { false },
                    onCancel = {},
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-pin-gate-locked-out", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PinGateLockedOut() {
        DynamicTheme(darkTheme = true) {
            PinGateScreen(
                error = stringResource(R.string.pin_locked_out),
                lockedOut = true,
                actions = PinGateActions(
                    onVerify = { false },
                    onCancel = {},
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-pin-setup-mismatch", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PinSetupMismatch() {
        DynamicTheme(darkTheme = true) {
            PinSetupScreen(
                actions = PinSetupActions(
                    onSet = { false },
                    onCancel = {},
                ),
                initialFirst = "1234",
                initialSecond = "5678",
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-lock-downtime", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96LockDowntime() {
        DynamicTheme(darkTheme = true) {
            LockScreen(
                reason = Enforcer.BlockReason.Downtime,
                appLabel = "Galaxy Runner",
                actions = LockActions(onAskParent = {}, onClose = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-lock-school-time", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97LockSchoolTime() {
        DynamicTheme(darkTheme = true) {
            LockScreen(
                reason = Enforcer.BlockReason.SchoolTime,
                appLabel = "Video Tube",
                actions = LockActions(onAskParent = {}, onClose = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-lock-daily-limit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98LockDailyLimit() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(message = stringResource(R.string.bonus_grant_failed)) {
                LockScreen(
                    reason = Enforcer.BlockReason.DailyLimit,
                    appLabel = null,
                    actions = LockActions(onAskParent = {}, onClose = {}),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-lock-app-limit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99LockAppLimit() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(message = stringResource(R.string.pin_gate_unavailable)) {
                LockScreen(
                    reason = Enforcer.BlockReason.AppLimit,
                    appLabel = "Galaxy Runner",
                    actions = LockActions(onAskParent = {}, onClose = {}),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-detail-placeholder-select", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aDetailPlaceholderSelect() {
        DynamicTheme(darkTheme = true) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                ParentalControlsDetailPlaceholder(controlsEnabled = true)
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-detail-placeholder-paused", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bDetailPlaceholderPaused() {
        DynamicTheme(darkTheme = true) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                ParentalControlsDetailPlaceholder(controlsEnabled = false)
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-pin-save-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cPinSaveFailed() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(message = stringResource(R.string.pin_save_failed)) {
                PinSetupScreen(
                    actions = PinSetupActions(
                        onSet = { false },
                        onCancel = {},
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99d-setup-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dSetupUnavailable() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(message = stringResource(R.string.setup_unavailable)) {
                DashboardScreen(
                    state = SupervisionUiState(
                        controlsEnabled = false,
                        enforcementAvailable = false,
                        dailyLimitMinutes = null,
                        apps = emptyList(),
                        loading = false,
                    ),
                    actions = noDashboardActions,
                )
            }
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
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp),
            ) {
                Text(message)
            }
        }
    }
}
