package com.vayunmathur.things.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.things.R
import com.vayunmathur.things.intents.PermissionsRationaleIntent
import com.vayunmathur.things.platform.DeviceController.LinkState
import com.vayunmathur.things.platform.Sex
import com.vayunmathur.things.ui.dialogs.DevicePickerDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_LAST_UPDATED_MS = 1_788_277_018_000L
private const val SAMPLE_BLE_SCAN_ERROR_CODE = 2

/**
 * Non-store screenshot captures (`group = "translate"`) covering every remaining UI state,
 * dialog, rationale screen, and snackbar message in `:things` so `git.maproj.org/translate`
 * has exact red-box context for all translatable UI strings.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-home-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90HomeEmpty() {
        DynamicTheme(darkTheme = true) {
            HomePage(
                bottlePaired = false,
                bottleLink = LinkState.Waiting,
                bottleConnectionState = "",
                tempC = null,
                tds = null,
                batteryPct = null,
                charging = false,
                volumePct = null,
                lastUpdatedMillis = null,
                scalePaired = false,
                scaleLink = LinkState.Waiting,
                scaleConnectionState = "",
                scaleUserSlot = null,
                scaleSex = Sex.Male,
                scaleAge = "30",
                scaleHeight = "178",
                scaleAthlete = false,
                onScaleSexChange = {},
                onScaleAgeChange = {},
                onScaleHeightChange = {},
                onScaleAthleteChange = {},
                onForgetBottle = {},
                onForgetScale = {},
                onOpenDevices = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-home-waiting-unregistered", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91HomeWaitingUnregistered() {
        DynamicTheme(darkTheme = true) {
            HomePage(
                bottlePaired = true,
                bottleLink = LinkState.Connected,
                bottleConnectionState = "Connected",
                tempC = null,
                tds = null,
                batteryPct = null,
                charging = false,
                volumePct = null,
                lastUpdatedMillis = null,
                scalePaired = true,
                scaleLink = LinkState.Connected,
                scaleConnectionState = "Connected — step on scale",
                scaleUserSlot = null,
                scaleSex = Sex.Male,
                scaleAge = "30",
                scaleHeight = "178",
                scaleAthlete = false,
                onScaleSexChange = {},
                onScaleAgeChange = {},
                onScaleHeightChange = {},
                onScaleAthleteChange = {},
                onForgetBottle = {},
                onForgetScale = {},
                onOpenDevices = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-home-bottle-charging", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92HomeBottleCharging() {
        DynamicTheme(darkTheme = true) {
            HomePage(
                bottlePaired = true,
                bottleLink = LinkState.Connected,
                bottleConnectionState = "Connected",
                tempC = 22,
                tds = 85,
                batteryPct = 75,
                charging = true,
                volumePct = 60,
                lastUpdatedMillis = FIXED_LAST_UPDATED_MS,
                scalePaired = false,
                scaleLink = LinkState.Waiting,
                scaleConnectionState = "",
                scaleUserSlot = null,
                scaleSex = Sex.Male,
                scaleAge = "30",
                scaleHeight = "178",
                scaleAthlete = false,
                onScaleSexChange = {},
                onScaleAgeChange = {},
                onScaleHeightChange = {},
                onScaleAthleteChange = {},
                onForgetBottle = {},
                onForgetScale = {},
                onOpenDevices = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-picker-no-devices", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93PickerNoDevices() {
        DynamicTheme(darkTheme = true) {
            DevicePickerDialog(
                searching = false,
                entries = emptyList(),
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-permissions-granted", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PermissionsGranted() {
        DynamicTheme(darkTheme = true) {
            PermissionsPage(
                bluetooth = PermissionState.Granted,
                healthConnect = PermissionState.Needed,
                onRequestBluetooth = {},
                onRequestHealthConnect = {},
                onResolveBluetooth = {},
                onResolveHealthConnect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-permissions-rationale", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PermissionsRationale() {
        DynamicTheme(darkTheme = true) {
            PermissionsRationaleContent(
                mode = PermissionsRationaleIntent.Mode.SHOW_RATIONALE,
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-permissions-rationale-usage", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PermissionsRationaleUsage() {
        DynamicTheme(darkTheme = true) {
            PermissionsRationaleContent(
                mode = PermissionsRationaleIntent.Mode.VIEW_USAGE,
                onDone = {},
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "97-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97Snackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                ) {
                    val messages =
                        listOf(
                            stringResource(R.string.scale_reset_scheduled),
                            stringResource(R.string.health_connect_unavailable),
                            stringResource(R.string.health_connect_permission_required),
                            stringResource(R.string.health_connect_sync_failed),
                            stringResource(R.string.ble_scan_failed, SAMPLE_BLE_SCAN_ERROR_CODE),
                            stringResource(R.string.ble_permission_required),
                        )
                    messages.forEach { message ->
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.inverseSurface,
                            shadowElevation = 4.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = message,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
