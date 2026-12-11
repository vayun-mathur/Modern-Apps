package com.vayunmathur.things.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.ScaleBleManager
import com.vayunmathur.things.platform.stopScaleScan

@Composable
internal fun ScalePickerEntry(
    onScaleDeviceClick: (ScaleBleManager.ScaleBleDevice) -> Unit,
    onPop: () -> Unit,
) {
    DisposableEffect(Unit) {
        onDispose { DeviceController.stopScaleScan() }
    }
    DevicePickerDialog(
        searching = DeviceController.scaleScanning.value,
        entries = DeviceController.scaleDevices.map { it.name to it.address },
        onPick = { address ->
            DeviceController.scaleDevices
                .firstOrNull { it.address == address }
                ?.let(onScaleDeviceClick)
            onPop()
        },
        onDismiss = {
            DeviceController.stopScaleScan()
            onPop()
        },
    )
}
