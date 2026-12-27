package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconReceipt
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.OrderShipment
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.domain.MerchantUrls
import com.vayunmathur.shop.domain.MoneyFormat
import com.vayunmathur.shop.platform.trackingStatusRes
import java.text.DateFormat
import java.time.OffsetDateTime
import java.util.Date
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed

/**
 * Stateless orders list: checkout history plus merchant-reported delivery
 * tracking. The merchant's order page stays the authoritative record.
 */
@Composable
fun OrdersContent(
    orders: List<PlacedOrder>,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onDeleteOrder: (PlacedOrder) -> Unit = {},
    onAddShipment: () -> Unit = {},
    onEditShipment: (PlacedOrder) -> Unit = {},
    onMarkDelivered: (PlacedOrder) -> Unit = {},
    onCopyTracking: (String) -> Unit = {},
) {
    val horizontalMargin = paneContentMargin()
    val expanded = isExpandedWidth()
    AppScaffold(
        title = stringResource(R.string.orders),
        actions = {
            if (orders.isNotEmpty()) {
                TextButton(onClick = onAddShipment) {
                    Text(stringResource(R.string.add_order))
                }
            }
        },
        isRefreshing = refreshing,
        onRefresh = onRefresh,
    ) { padding ->
        if (orders.isEmpty()) {
            // Guard empty branch on refresh: scaffold indicator shows over empty area.
            if (!refreshing) {
                EmptyState(
                    title = stringResource(R.string.no_orders_yet),
                    message = stringResource(R.string.orders_empty_hint),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    icon = { IconReceipt(modifier = Modifier.size(48.dp)) },
                    action = {
                        Button(onClick = onAddShipment) {
                            Text(stringResource(R.string.add_order))
                        }
                    },
                )
            }
        } else if (expanded) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 360.dp),
                contentPadding = PaddingValues(horizontal = horizontalMargin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                gridItemsIndexed(orders, key = ::orderRowKey) { _, order ->
                    OrderItemCard(
                        order = order,
                        onOpenUrl = onOpenUrl,
                        onCopyTracking = onCopyTracking,
                        onEditShipment = onEditShipment,
                        onMarkDelivered = onMarkDelivered,
                        onDeleteOrder = onDeleteOrder,
                    )
                }
            }
        } else {
            DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = horizontalMargin, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(orders, key = ::orderRowKey) { _, order ->
                        OrderItemCard(
                            order = order,
                            onOpenUrl = onOpenUrl,
                            onCopyTracking = onCopyTracking,
                            onEditShipment = onEditShipment,
                            onMarkDelivered = onMarkDelivered,
                            onDeleteOrder = onDeleteOrder,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderItemCard(
    order: PlacedOrder,
    onOpenUrl: (String) -> Unit,
    onCopyTracking: (String) -> Unit,
    onEditShipment: (PlacedOrder) -> Unit,
    onMarkDelivered: (PlacedOrder) -> Unit,
    onDeleteOrder: (PlacedOrder) -> Unit,
) {
    if (order.isManualShipment) {
        ManualShipmentCard(
            order = order,
            onOpenUrl = onOpenUrl,
            onCopyTracking = onCopyTracking,
            onEdit = { onEditShipment(order) },
            onMarkDelivered = { onMarkDelivered(order) },
            onDelete = { onDeleteOrder(order) },
        )
    } else {
        OrderRow(order = order, onOpen = onOpenUrl, onDelete = { onDeleteOrder(order) })
    }
}

private fun orderRowKey(
    index: Int,
    order: PlacedOrder,
): String = "$index-${order.shopDomain}-${order.checkoutId}-${order.placedAtMs}"

@Composable
private fun OrderRow(
    order: PlacedOrder,
    onOpen: (String) -> Unit,
    onDelete: () -> Unit = {},
) {
    val tracking = order.tracking
    val completed = order.status == "completed"
    val placedTime =
        remember(order.placedAtMs) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(order.placedAtMs))
        }
    Card {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    order.displayName.ifBlank { stringResource(R.string.orders) },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                tracking?.label?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (order.isInProgress) {
                    IconButton(onClick = onDelete) { IconDelete() }
                }
            }
            Text(
                stringResource(
                    R.string.order_summary_format,
                    pluralStringResource(R.plurals.order_items, order.itemCount, order.itemCount),
                    MoneyFormat.format(order.total),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                when {
                    tracking != null -> stringResource(trackingStatusRes(tracking.status))
                    completed -> stringResource(R.string.order_placed)
                    else -> stringResource(R.string.checkout_pending)
                },
                style = MaterialTheme.typography.labelLarge,
                color =
                    if (tracking?.status == "delivery_issue") {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (tracking != null && tracking.refundedTotal > 0) {
                val refunded = MoneyFormat.format(Money(tracking.refundedTotal, tracking.currency))
                Text(
                    stringResource(R.string.tracking_refunded, refunded),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            tracking?.shipments?.forEach { ShipmentRow(it, onOpen) }
            Text(
                placedTime,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val orderUrl =
                tracking?.permalinkUrl?.let(MerchantUrls::httpsUrl)
                    ?: order.continueUrl.takeIf { it.isNotBlank() }
            if (orderUrl != null) {
                Spacer(Modifier.height(4.dp))
                Button(onClick = { onOpen(orderUrl) }) {
                    Text(stringResource(if (completed) R.string.view_order else R.string.continue_in_browser))
                }
            }
        }
    }
}

@Composable
private fun ShipmentRow(
    shipment: OrderShipment,
    onOpen: (String) -> Unit,
) {
    val displayTime = remember(shipment.occurredAt) { shipment.occurredAt.toDisplayTime() }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val headline =
            listOfNotNull(
                shipment.carrier,
                stringResource(trackingStatusRes(shipment.status)),
                displayTime,
            ).joinToString(" · ")
        Text(headline, style = MaterialTheme.typography.bodyMedium)
        shipment.description?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val trackingUrl = shipment.trackingUrl?.let(MerchantUrls::httpsUrl)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
            shipment.trackingNumber?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
            if (trackingUrl != null) {
                OutlinedButton(onClick = { onOpen(trackingUrl) }) {
                    Text(stringResource(R.string.track_package))
                }
            }
        }
    }
}

private fun String.toDisplayTime(): String? =
    runCatching {
        DateFormat
            .getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(OffsetDateTime.parse(this).toInstant().toEpochMilli()))
    }.getOrNull()
