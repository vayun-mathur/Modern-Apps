package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.data.EuiccInfo
import com.vayunmathur.euicc.data.Notification
import com.vayunmathur.euicc.data.Profile
import com.vayunmathur.euicc.platform.DownloadState
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.euicc.ui.dialogs.DisableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EidDialog
import com.vayunmathur.euicc.ui.dialogs.EnableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EraseProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.RenameDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.NavBackStack

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store-listing images for `:euicc`, rendered from Compose previews instead of an
 * instrumented test on a device (which is impossible here — the LPA needs a
 * platform-signed install and a real eUICC).
 *
 * `./gradlew :euicc:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/euicc/`, where `release.sh` picks them up.
 *
 * Each preview must carry @PreviewTest as well as @Preview and be a member of a
 * class (not a top-level function) or the screenshot engine silently skips it.
 * Everything is a literal so the output is reproducible from a clean checkout.
 */
class MetadataPreviews {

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
        Notification(seqNumber = 4, operation = "install", address = "rsp.travelesim.com"),
    )

    private val sampleInfo = EuiccInfo(svn = "2.2.0")

    @PreviewTest
    @Preview(name = "1-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Profiles() {
        DynamicTheme(darkTheme = true) {
            EuiccHomeScreen(
                state = EuiccScreenState(
                    loading = false,
                    eid = "89044000001234567890123456789012",
                    info = sampleInfo,
                    profiles = sampleProfiles,
                    notifications = sampleNotifications,
                ),
                backStack = NavBackStack(arrayOf(Route.Home)),
                onReload = {},
                onAddSim = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-home-empty", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Empty() {
        DynamicTheme(darkTheme = true) {
            EuiccHomeScreen(
                state = EuiccScreenState(
                    loading = false,
                    eid = "89044000001234567890123456789012",
                    info = sampleInfo,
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
    @Preview(name = "3-profile-detail", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview3Expanded() {
        DynamicTheme(darkTheme = true) {
            // Expanded windows keep the profile list visible while the selected
            // profile's detail opens beside it instead of covering it.
            val state = EuiccScreenState(
                loading = false,
                eid = "89044000001234567890123456789012",
                info = sampleInfo,
                profiles = sampleProfiles,
                notifications = sampleNotifications,
            )
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    EuiccHomeScreen(
                        state = state,
                        backStack = NavBackStack(arrayOf(Route.Home)),
                        onReload = {},
                        onAddSim = {},
                    )
                }
                Box(Modifier.weight(0.6f).fillMaxHeight()) {
                    ProfileDetailScreen(
                        iccid = sampleProfiles.first().iccid,
                        state = state,
                        backStack = NavBackStack(arrayOf(Route.Home)),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "4-device-info", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4DeviceInfo() {
        DynamicTheme(darkTheme = true) {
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
        }
    }

    @PreviewTest
    @Preview(name = "5-add-sim", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5AddSim() {
        DynamicTheme(darkTheme = true) {
            AddSimScreen(backStack = NavBackStack(arrayOf(Route.Home, Route.AddSim)))
        }
    }

    @PreviewTest
    @Preview(name = "6-scan-qr", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6ScanQr() {
        DynamicTheme(darkTheme = true) {
            QrScannerScreen(
                backStack = NavBackStack(arrayOf(Route.Home, Route.ScanQr)),
                onResult = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-activation-code", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7ActivationCode() {
        DynamicTheme(darkTheme = true) {
            ActivationCodeScreen(backStack = NavBackStack(arrayOf(Route.Home, Route.ActivationCode)))
        }
    }

    @PreviewTest
    @Preview(name = "8-download", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8Download() {
        DynamicTheme(darkTheme = true) {
            DownloadScreen(
                activationCode = "LPA:1\$smdp.example.com\$MATCH1",
                imei = null,
                confirmationCode = null,
                state = DownloadState.Confirm(carrier = "Example Mobile", profileName = "Example Prepaid"),
                onStart = { _, _, _ -> },
                onConfirm = {},
                onSubmitCode = {},
                onCancelSession = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-eid-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9EidDialog() {
        DynamicTheme(darkTheme = true) {
            EidDialog(eid = "89044000001234567890123456789012", onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "10-enable-profile-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10EnableProfileDialog() {
        DynamicTheme(darkTheme = true) {
            EnableProfileDialogContent(profileLabel = "Global Data 5GB", currentLabel = "Work", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "11-disable-profile-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11DisableProfileDialog() {
        DynamicTheme(darkTheme = true) {
            DisableProfileDialogContent(profileLabel = "Work", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "12-erase-profile-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12EraseProfileDialog() {
        DynamicTheme(darkTheme = true) {
            EraseProfileDialogContent(profileLabel = "Work", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "13-rename-profile-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13RenameProfileDialog() {
        DynamicTheme(darkTheme = true) {
            RenameDialog(profile = sampleProfiles.first(), onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "14-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14Loading() {
        DynamicTheme(darkTheme = true) {
            EuiccLoadingScreen()
        }
    }
}
