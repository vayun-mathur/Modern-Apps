package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.data.EuiccInfo
import com.vayunmathur.euicc.data.Notification
import com.vayunmathur.euicc.data.Profile
import com.vayunmathur.euicc.platform.DownloadState
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.euicc.ui.dialogs.EnableProfileDialogContent
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

/** Phone-shaped viewport matching [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-context screenshot previews (`group = "translate"`) covering every
 * non-store UI state in `:euicc` (detail placeholder, disabled profile, error
 * states, permission wall, camera error, download wizard phases, and snackbars)
 * so every translatable string gets a red-box capture in `strings.json`.
 */
class TranslatePreviews {

    private val sampleProfiles = listOf(
        Profile(
            iccid = "9810320000000000001",
            iccidDisplay = "8901234567890000001",
            state = "enabled",
            profileClass = "operational",
            nickname = "Work",
            serviceProvider = "Example Mobile",
            name = "Example Prepaid",
        ),
        Profile(
            iccid = "9810320000000000002",
            iccidDisplay = "8901234567890000002",
            state = "disabled",
            profileClass = "operational",
            serviceProvider = "Travel eSIM",
            name = "Global Data 5GB",
        ),
    )

    private val sampleNotifications = listOf(
        Notification(seqNumber = 3, operation = "enable", address = "smdp.example.com"),
    )

    private val sampleInfo = EuiccInfo(svn = "2.2.0")

    @PreviewTest
    @Preview(name = "90-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            EuiccDetailPlaceholder(
                state = EuiccScreenState(
                    loading = false,
                    eid = "89044000001234567890123456789012",
                    info = sampleInfo,
                    profiles = sampleProfiles,
                    notifications = sampleNotifications,
                ),
                onAddSim = {},
                onDeviceInfo = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-disabled-profile-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91DisabledProfileError() {
        DynamicTheme(darkTheme = true) {
            val disabledProfile = sampleProfiles[1]
            ProfileDetailScreen(
                iccid = disabledProfile.iccid,
                state = EuiccScreenState(
                    loading = false,
                    error = stringResource(R.string.operation_failed_code, 5),
                    eid = "89044000001234567890123456789012",
                    info = sampleInfo,
                    profiles = sampleProfiles,
                    notifications = sampleNotifications,
                ),
                backStack = NavBackStack(arrayOf(Route.Home, Route.ProfileDetail(disabledProfile.iccid))),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-enable-no-current-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92EnableNoCurrentDialog() {
        DynamicTheme(darkTheme = true) {
            EnableProfileDialogContent(
                profileLabel = "Global Data 5GB",
                currentLabel = null,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-device-info-empty-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93DeviceInfoEmptyError() {
        DynamicTheme(darkTheme = true) {
            DeviceInfoScreen(
                state = EuiccScreenState(
                    loading = false,
                    error = stringResource(R.string.operation_failed),
                    eid = null,
                    info = null,
                    profiles = emptyList(),
                    notifications = emptyList(),
                ),
                backStack = NavBackStack(arrayOf(Route.Home, Route.DeviceInfo)),
                onRemoveNotification = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-home-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94HomeUnavailable() {
        DynamicTheme(darkTheme = true) {
            EuiccHomeScreen(
                state = EuiccScreenState(
                    loading = false,
                    error = stringResource(R.string.euicc_unavailable),
                    profiles = emptyList(),
                    notifications = emptyList(),
                ),
                backStack = NavBackStack(arrayOf(Route.Home)),
                onReload = {},
                onAddSim = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-qr-permission-denied", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95QrPermissionDenied() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.scan_qr_title),
                onNavigateBack = {},
            ) { pad ->
                QrPermissionDeniedBody(
                    modifier = Modifier.fillMaxSize().padding(pad),
                    onRequest = {},
                    onOpenSettings = {},
                    onCancel = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-qr-camera-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96QrCameraError() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.scan_qr_title),
                onNavigateBack = {},
            ) { pad ->
                QrScannerGrantedBody(
                    modifier = Modifier.fillMaxSize().padding(pad),
                    onResult = {},
                    onCancel = {},
                    initialCameraFailed = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-confirmation-code-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ConfirmationCodeError() {
        DynamicTheme(darkTheme = true) {
            DownloadScreen(
                activationCode = "LPA:1\$smdp.example.com\$MATCH1\$1",
                imei = null,
                confirmationCode = null,
                state = DownloadState.AwaitingConfirmationCode(carrier = "Example Mobile", error = true),
                onStart = { _, _, _ -> },
                onConfirm = {},
                onSubmitCode = {},
                onCancelSession = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-confirmation-code-no-carrier", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ConfirmationCodeNoCarrier() {
        DynamicTheme(darkTheme = true) {
            DownloadScreen(
                activationCode = "LPA:1\$smdp.example.com\$MATCH1\$1",
                imei = null,
                confirmationCode = null,
                state = DownloadState.AwaitingConfirmationCode(carrier = null, error = false),
                onStart = { _, _, _ -> },
                onConfirm = {},
                onSubmitCode = {},
                onCancelSession = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-download-installing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DownloadInstalling() {
        DynamicTheme(darkTheme = true) {
            DownloadScreen(
                activationCode = "LPA:1\$smdp.example.com\$MATCH1",
                imei = null,
                confirmationCode = null,
                state = DownloadState.Installing(progress = 0.65f),
                onStart = { _, _, _ -> },
                onConfirm = {},
                onSubmitCode = {},
                onCancelSession = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-download-complete", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100DownloadComplete() {
        DynamicTheme(darkTheme = true) {
            DownloadScreen(
                activationCode = "LPA:1\$smdp.example.com\$MATCH1",
                imei = null,
                confirmationCode = null,
                state = DownloadState.Complete(carrier = "Example Mobile"),
                onStart = { _, _, _ -> },
                onConfirm = {},
                onSubmitCode = {},
                onCancelSession = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-download-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101DownloadFailed() {
        DynamicTheme(darkTheme = true) {
            DownloadScreen(
                activationCode = "LPA:1\$smdp.example.com\$MATCH1",
                imei = null,
                confirmationCode = null,
                state = DownloadState.Failed(message = "SM-DP+ rejected the activation code."),
                onStart = { _, _, _ -> },
                onConfirm = {},
                onSubmitCode = {},
                onCancelSession = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-eid-copied-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102EidCopiedSnackbar() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                DeviceInfoScreen(
                    state = EuiccScreenState(
                        loading = false,
                        eid = "89044000001234567890123456789012",
                        info = sampleInfo,
                        profiles = sampleProfiles,
                        notifications = sampleNotifications,
                    ),
                    backStack = NavBackStack(arrayOf(Route.Home, Route.DeviceInfo)),
                    onRemoveNotification = {},
                )
                Snackbar(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(Spacing.lg),
                ) {
                    Text(stringResource(R.string.eid_copied))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-notification-removed-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103NotificationRemovedSnackbar() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                DeviceInfoScreen(
                    state = EuiccScreenState(
                        loading = false,
                        eid = "89044000001234567890123456789012",
                        info = sampleInfo,
                        profiles = sampleProfiles,
                        notifications = emptyList(),
                    ),
                    backStack = NavBackStack(arrayOf(Route.Home, Route.DeviceInfo)),
                    onRemoveNotification = {},
                )
                Snackbar(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(Spacing.lg),
                ) {
                    Text(stringResource(R.string.notification_removed))
                }
            }
        }
    }
}
