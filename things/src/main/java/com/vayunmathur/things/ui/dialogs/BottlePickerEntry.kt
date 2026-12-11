package com.vayunmathur.things.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.vayunmathur.things.platform.BleManager
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.stopBottleScan

@Composable
internal fun BottlePickerEntry(
    onDeviceClick: (BleManager.BleDevice) -> Unit,
    onPop: () -> Unit,
) {
    DisposableEffect(Unit) {
        onDispose { DeviceController.stopBottleScan() }
    }
    DevicePickerDialog(
        searching = DeviceController.scanning.value,
        entries = DeviceController.discoveredDevices.map { it.name to it.address },
        onPick = { address ->
            DeviceController.discoveredDevices
                .firstOrNull { it.address == address }
                ?.let(onDeviceClick)
            onPop()
        },
        onDismiss = {
            DeviceController.stopBottleScan()
            onPop()
        },
    )
}
