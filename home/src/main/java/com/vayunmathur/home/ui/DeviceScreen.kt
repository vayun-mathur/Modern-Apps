package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.platform.SharingCode
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Phone controls and management for one Matter device on the connected hub:
 * OnOff, LevelControl, ColorControl, DoorLock, sensor readouts, rename,
 * multi-admin sharing window, and removal.
 */
@Composable
fun DeviceScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long,
    status: String,
    sharingCode: SharingCode?,
    onNavigateBack: () -> Unit,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
    onOpenCommission: (Long) -> Unit,
    onRename: (Long, String) -> Unit,
    onOpenSharingWindow: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    val device = snapshot?.devices?.firstOrNull { it.nodeId == nodeId }
    val attrs = snapshot?.attributes.orEmpty()

    AppScaffold(
        title = device?.name ?: stringResource(R.string.device_title),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (status.isNotBlank()) {
                    Text(
                        status,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (device == null) {
                    Text(stringResource(R.string.device_missing))
                } else {
                    val matterState =
                        runCatching { CommissioningState.valueOf(device.commissioningState) }
                            .getOrDefault(CommissioningState.OPERATIONAL)
                    if (matterState != CommissioningState.OPERATIONAL) {
                        Text(
                            matterStateText(matterState),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        if (
                            matterState == CommissioningState.DISCOVERED ||
                            matterState == CommissioningState.FAILED
                        ) {
                            Button(
                                onClick = { onOpenCommission(nodeId) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.matter_commission)) }
                        }
                    }
                    val vendorId = device.vendorId
                    val productId = device.productId
                    if (vendorId != null && productId != null) {
                        Text(
                            stringResource(R.string.matter_vendor_product, vendorId, productId),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    DeviceControlsSection(
                        device = device,
                        attributes = attrs,
                        onCommand = onCommand,
                    )

                    DeviceManagementSection(
                        nodeId = nodeId,
                        currentName = device.name,
                        matterState = matterState,
                        sharingCode = sharingCode,
                        onRename = onRename,
                        onOpenSharingWindow = onOpenSharingWindow,
                        onRemove = onRemove,
                    )
                }
            }
        }
    }
}
