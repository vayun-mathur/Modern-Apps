package com.vayunmathur.share.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.share.R
import com.vayunmathur.share.platform.discovery.DiscoverySource
import com.vayunmathur.share.platform.discovery.NearbyDevice

@Composable
fun DeviceRow(device: NearbyDevice, onTap: () -> Unit) {
    val canConnect = device.host != null && device.port != null
    val title = device.endpointName.ifBlank { device.endpointId }
    val subtitle = if (canConnect) {
        "${device.host}:${device.port}"
    } else {
        stringResource(R.string.share_waiting_for_address)
    }
    val sourceLabel = stringResource(
        when (device.source) {
            DiscoverySource.Nsd -> R.string.share_source_wifi
            DiscoverySource.Ble -> R.string.share_source_bluetooth
            DiscoverySource.Both -> R.string.share_source_both
            DiscoverySource.AirDrop -> R.string.share_source_airdrop
        },
    )
    Card(
        onClick = onTap,
        enabled = canConnect,
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    if (!canConnect) {
                        stateDescription = subtitle
                    }
                },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                sourceLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
