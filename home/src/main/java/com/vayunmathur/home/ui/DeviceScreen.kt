package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.LevelScale
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text

/**
 * Phone controls for one device: on/off and level where the device offers
 * those clusters. Commands go to the hub, which actuates and broadcasts
 * the resulting state back.
 */
@Composable
fun DeviceScreen(
    snapshot: HubSnapshotDto?,
    nodeId: Long,
    status: String,
    onNavigateBack: () -> Unit,
    onCommand: (Long, Int, Int, Int, Map<String, String>) -> Unit,
    onOpenCommission: (Long) -> Unit,
) {
    val device = snapshot?.devices?.firstOrNull { it.nodeId == nodeId }
    val endpointId = device?.endpoints?.firstOrNull()?.endpointId ?: 1
    val onOffValue =
        snapshot
            ?.attributes
            ?.firstOrNull {
                it.nodeId == nodeId && it.clusterId == ClusterId.ON_OFF && it.attributeId == OnOffAttribute.ON_OFF
            }?.value
    val levelValue =
        snapshot
            ?.attributes
            ?.firstOrNull {
                it.nodeId == nodeId &&
                    it.clusterId == ClusterId.LEVEL_CONTROL &&
                    it.attributeId == LevelAttribute.CURRENT_LEVEL
            }?.value
            ?.toIntOrNull() ?: 0
    // Local drag position. Hub state resyncs it only while the user is not
    // dragging: keying remember on the hub value would snap an in-progress
    // drag back to the last broadcast value, and the drag-end commit would
    // then send that stale value instead of where the finger stopped.
    var sliderLevel by remember { mutableFloatStateOf(levelValue.toFloat()) }
    var sliderDragging by remember { mutableStateOf(false) }
    LaunchedEffect(levelValue) {
        if (!sliderDragging) sliderLevel = levelValue.toFloat()
    }

    AppScaffold(
        title = device?.name ?: stringResource(R.string.device_title),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                Text(status, color = MaterialTheme.colorScheme.error)
            }
            if (device == null) {
                Text(stringResource(R.string.device_missing))
            } else {
                val clusters = device.endpoints.flatMap { it.clusterIds }
                if (device.backend == "MATTER_NODE") {
                    val matterState =
                        runCatching { CommissioningState.valueOf(device.commissioningState) }
                            .getOrDefault(CommissioningState.OPERATIONAL)
                    Text(matterStateText(matterState))
                    val vendorId = device.vendorId
                    val productId = device.productId
                    if (vendorId != null && productId != null) {
                        Text(stringResource(R.string.matter_vendor_product, vendorId, productId))
                    }
                    if (
                        matterState == CommissioningState.DISCOVERED ||
                        matterState == CommissioningState.FAILED
                    ) {
                        Button(
                            onClick = { onOpenCommission(nodeId) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.matter_commission))
                        }
                    }
                }
                if (ClusterId.ON_OFF in clusters) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_power)) },
                        supportingContent = { Text(if (onOffValue == "true") "On" else "Off") },
                        trailingContent = {
                            Switch(
                                checked = onOffValue == "true",
                                onCheckedChange = { on ->
                                    onCommand(
                                        nodeId,
                                        endpointId,
                                        ClusterId.ON_OFF,
                                        if (on) OnOffCommand.ON else OnOffCommand.OFF,
                                        emptyMap(),
                                    )
                                },
                            )
                        },
                    )
                }
                if (ClusterId.LEVEL_CONTROL in clusters) {
                    Text(stringResource(R.string.device_level), style = MaterialTheme.typography.titleSmall)
                    Slider(
                        value = sliderLevel,
                        onValueChange = {
                            sliderDragging = true
                            sliderLevel = it
                        },
                        valueRange = 0f..254f,
                        // The one commit point: exactly one MoveToLevel with
                        // the final position leaves the phone per drag. The
                        // hub actuates, persists and broadcasts the level it
                        // actually took, which folds back into the slider.
                        onValueChangeFinished = {
                            sliderDragging = false
                            onCommand(
                                nodeId,
                                endpointId,
                                ClusterId.LEVEL_CONTROL,
                                LevelCommand.MOVE_TO_LEVEL,
                                mapOf(
                                    LevelCommand.ARG_LEVEL to
                                        LevelScale.fromSlider(sliderLevel).toString(),
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.device_level_value, LevelScale.fromSlider(sliderLevel)))
                }
                if (clusters.isEmpty()) {
                    Text(stringResource(R.string.device_no_controls))
                }
            }
        }
    }
}
