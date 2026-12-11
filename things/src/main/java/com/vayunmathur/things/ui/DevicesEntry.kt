package com.vayunmathur.things.ui

import androidx.compose.runtime.Composable

@Composable
internal fun DevicesEntry(
    onScanClick: () -> Unit,
    onScaleScanClick: () -> Unit,
    onNavigateBack: (() -> Unit)?,
    onOpenBottlePicker: () -> Unit = {},
    onOpenScalePicker: () -> Unit = {},
) {
    DevicesPage(
        onScanClick = onScanClick,
        onScaleScanClick = onScaleScanClick,
        onNavigateBack = onNavigateBack,
        onOpenBottlePicker = onOpenBottlePicker,
        onOpenScalePicker = onOpenScalePicker,
    )
}
