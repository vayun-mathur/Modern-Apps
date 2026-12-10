package com.vayunmathur.things

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.things.platform.BleManager
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.ScaleBleManager
import com.vayunmathur.things.platform.requestScaleReset
import com.vayunmathur.things.platform.stopBottleScan
import com.vayunmathur.things.platform.stopScaleScan
import com.vayunmathur.things.ui.DevicesEntry
import com.vayunmathur.things.ui.HomeEntry
import com.vayunmathur.things.ui.ThingsLoadingScreen
import com.vayunmathur.things.ui.dialogs.DevicePickerDialog
import com.vayunmathur.things.ui.dialogs.ResetScaleConfirmDialog

/**
 * Device state is read inside each `entry` block rather than passed in from the Activity.
 *
 * [MainNavigation]'s `NavDisplay` caches a `NavEntry` per route, so its content lambda is captured
 * once and anything read in an enclosing scope and passed down is frozen at that first composition
 * — the screen then only refreshes when the entry is rebuilt by navigating. Reading
 * [DeviceController] here subscribes the entry's own recompose scope, so live BLE updates land.
 */
@Composable
fun Navigation(
    onScanClick: () -> Unit,
    onDeviceClick: (BleManager.BleDevice) -> Unit,
    onForgetBottle: () -> Unit,
    onScaleScanClick: () -> Unit,
    onScaleDeviceClick: (ScaleBleManager.ScaleBleDevice) -> Unit,
    onForgetScale: () -> Unit,
) {
    val hasLoaded by DeviceController.hasLoaded.collectAsState()
    // Start on Route.Loading until persisted device pairings load, then resolve in place to Home.
    // Devices are powered off most of the time, so Home is always the target root.
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Home },
    )

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            ThingsLoadingScreen()
        }
        entry<Route.Home>(SiblingPage()) {
            HomeEntry(
                onForgetBottle = onForgetBottle,
                onForgetScale = onForgetScale,
                onOpenDevices = { backStack.add(Route.Devices) },
                onOpenResetConfirm = { backStack.add(Route.ResetScaleConfirmDialog) },
            )
        }
        entry<Route.Devices>(SiblingPage()) {
            DevicesEntry(
                onScanClick = onScanClick,
                onDeviceClick = onDeviceClick,
                onScaleScanClick = onScaleScanClick,
                onScaleDeviceClick = onScaleDeviceClick,
                onNavigateBack = if (backStack.backStack.size > 1) {
                    { backStack.pop() }
                } else {
                    null
                },
                onOpenBottlePicker = { backStack.add(Route.BottlePickerDialog) },
                onOpenScalePicker = { backStack.add(Route.ScalePickerDialog) },
            )
        }
        entry<Route.BottlePickerDialog>(metadata = DialogPage()) {
            DevicePickerDialog(
                searching = DeviceController.scanning.value,
                entries = DeviceController.discoveredDevices.map { it.name to it.address },
                onPick = { address ->
                    DeviceController.discoveredDevices.firstOrNull { it.address == address }
                        ?.let(onDeviceClick)
                    backStack.pop()
                },
                onDismiss = {
                    DeviceController.stopBottleScan()
                    backStack.pop()
                },
            )
        }
        entry<Route.ScalePickerDialog>(metadata = DialogPage()) {
            DevicePickerDialog(
                searching = DeviceController.scaleScanning.value,
                entries = DeviceController.scaleDevices.map { it.name to it.address },
                onPick = { address ->
                    DeviceController.scaleDevices.firstOrNull { it.address == address }
                        ?.let(onScaleDeviceClick)
                    backStack.pop()
                },
                onDismiss = {
                    DeviceController.stopScaleScan()
                    backStack.pop()
                },
            )
        }
        entry<Route.ResetScaleConfirmDialog>(metadata = DialogPage()) {
            ResetScaleConfirmDialog(
                onConfirm = { DeviceController.requestScaleReset() },
                onDismiss = { backStack.pop() },
            )
        }
    }
}

