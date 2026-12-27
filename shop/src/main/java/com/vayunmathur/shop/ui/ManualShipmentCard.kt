package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.domain.ManualShipmentStatus
import com.vayunmathur.shop.domain.ShipmentCarrier
import com.vayunmathur.shop.platform.trackingStatusRes
import java.text.DateFormat
import java.util.Date

/** Displays one user-added manual tracked shipment with status pill and quick actions. */
@Composable
fun ManualShipmentCard(
    order: PlacedOrder,
    onOpenUrl: (String) -> Unit,
    onCopyTracking: (String) -> Unit,
    onEdit: () -> Unit,
    onMarkDelivered: () -> Unit,
    onDelete: () -> Unit,
) {
    val manual = order.manualShipment ?: return
    val carrier = ShipmentCarrier.fromId(manual.carrierId)
    val carrierLabel = carrier.brandName ?: stringResource(R.string.carrier_other)
    val status = ManualShipmentStatus.fromWire(manual.status)
    val trackingUrl =
        remember(carrier, manual.trackingNumber, manual.customTrackingUrl) {
            ShipmentCarrier.trackingUrl(carrier, manual.trackingNumber, manual.customTrackingUrl)
        }
    val placedTime =
        remember(order.placedAtMs) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(order.placedAtMs))
        }
    val (pillContainer, pillContent) =
        when (status) {
            ManualShipmentStatus.DELIVERED ->
                MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
            ManualShipmentStatus.OUT_FOR_DELIVERY ->
                MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
            ManualShipmentStatus.IN_TRANSIT ->
                MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
            ManualShipmentStatus.PENDING ->
                MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        }

    Card {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = manual.title.ifBlank { stringResource(R.string.orders) },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (manual.sender.isNotBlank()) {
                        Text(
                            text = manual.sender,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onEdit) { IconEdit() }
                IconButton(onClick = onDelete) { IconDelete() }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = pillContainer,
                    contentColor = pillContent,
                ) {
                    Text(
                        text = stringResource(trackingStatusRes(status.wireValue)),
                        style = MaterialTheme.typography.labelMedium,
                        modifier =
                            Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Text(
                    text = carrierLabel,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (manual.trackingNumber.isNotBlank()) {
                Text(
                    text = manual.trackingNumber,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (manual.notes.isNotBlank()) {
                Text(
                    text = manual.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = placedTime,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(2.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (trackingUrl != null) {
                    Button(onClick = { onOpenUrl(trackingUrl) }) {
                        Text(stringResource(R.string.track_package))
                    }
                }
                if (manual.trackingNumber.isNotBlank()) {
                    OutlinedButton(onClick = { onCopyTracking(manual.trackingNumber) }) {
                        Text(stringResource(R.string.copy_tracking))
                    }
                }
                if (status != ManualShipmentStatus.DELIVERED) {
                    OutlinedButton(onClick = onMarkDelivered) {
                        Text(stringResource(R.string.mark_delivered))
                    }
                }
            }
        }
    }
}
