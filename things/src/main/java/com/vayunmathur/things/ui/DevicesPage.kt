package com.vayunmathur.things.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.things.R

private val DEVICES_EXPANDED_MAX_WIDTH = 920.dp

/**
 * Purely an "add a device" screen: one button per supported device type. Everything about a device
 * you already own — status, readings, forgetting it — lives on [HomePage] instead, so this screen
 * has nothing to say once both devices are paired.
 *
 * Picking happens in a dialog rather than inline, so the page itself stays two buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesPage(
    onScanClick: () -> Unit,
    onScaleScanClick: () -> Unit,
    onNavigateBack: (() -> Unit)?,
    onOpenBottlePicker: () -> Unit = {},
    onOpenScalePicker: () -> Unit = {},
) {
    val expanded = isExpandedWidth()
    AppScaffold(
        title = stringResource(R.string.add_device),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (expanded) DEVICES_EXPANDED_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (expanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        DeviceConnectButton(
                            label = stringResource(R.string.connect_new_bottle),
                            onClick = {
                                onScanClick()
                                onOpenBottlePicker()
                            },
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 88.dp),
                        )
                        DeviceConnectButton(
                            label = stringResource(R.string.connect_new_scale),
                            onClick = {
                                onScaleScanClick()
                                onOpenScalePicker()
                            },
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 88.dp),
                        )
                    }
                } else {
                    DeviceConnectButton(
                        label = stringResource(R.string.connect_new_bottle),
                        onClick = {
                            onScanClick()
                            onOpenBottlePicker()
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 72.dp),
                    )
                    DeviceConnectButton(
                        label = stringResource(R.string.connect_new_scale),
                        onClick = {
                            onScaleScanClick()
                            onOpenScalePicker()
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 72.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceConnectButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
