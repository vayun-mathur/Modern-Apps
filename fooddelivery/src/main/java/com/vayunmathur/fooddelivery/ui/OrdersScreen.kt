package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.OrderStore
import com.vayunmathur.fooddelivery.domain.ExternalUrls
import com.vayunmathur.fooddelivery.domain.MoneyFormat
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.fooddelivery.platform.BrowserHandoff
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconPackage
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.sharedText
import kotlinx.coroutines.launch

@Composable
fun OrdersScreen(onTrackOrder: (String) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var orders by remember { mutableStateOf<List<FoodOrderRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshNonce) {
        loading = true
        AppInit.awaitReady()
        val stored = OrderStore.getAll(context)
        orders = stored
        stored.filterNot { it.isTerminal }.forEach { record ->
            foodBackend()
                .getOrderStatus(record.sessionId)
                .onSuccess { status ->
                    OrderStore.applyStatus(context, record.sessionId, status)
                }
        }
        orders = OrderStore.getAll(context)
        loading = false
    }

    OrdersContent(
        orders = orders,
        loading = loading,
        onRefresh = { refreshNonce++ },
        onTrackOrder = onTrackOrder,
        onOpenUrl = { url -> BrowserHandoff.openExternalHttps(context = context, url = url) },
        onDeleteOrder = { sessionId ->
            scope.launch {
                orders = OrderStore.remove(context, sessionId)
            }
        },
    )
}

/** Stateless orders list for [OrdersScreen] and screenshot previews. */
@Composable
internal fun OrdersContent(
    orders: List<FoodOrderRecord>,
    loading: Boolean,
    onRefresh: () -> Unit = {},
    onTrackOrder: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    onDeleteOrder: (String) -> Unit = {},
) {
    val margin = paneContentMargin()
    AppScaffold(
        topBar = {},
        isRefreshing = loading,
        onRefresh = onRefresh,
    ) { padding ->
        if (loading && orders.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding))
        } else if (orders.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_orders_yet),
                message = stringResource(R.string.your_order_history_will_appear_here),
                icon = { IconPackage() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 340.dp),
                contentPadding = PaddingValues(horizontal = margin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(padding),
            ) {
                items(orders, key = { it.sessionId }) { order ->
                    OrderCard(
                        order = order,
                        onTrack = { onTrackOrder(order.sessionId) },
                        onContinueCheckout =
                            order.continueUrl
                                .takeIf { order.isPendingCheckout && ExternalUrls.httpsUrl(it) != null }
                                ?.let { url -> { onOpenUrl(url) } },
                        onOpenTrackingUrl =
                            order.trackingUrl
                                ?.takeIf { ExternalUrls.httpsUrl(it) != null }
                                ?.let { url -> { onOpenUrl(url) } },
                        onDelete =
                            if (order.isPendingCheckout) {
                                { onDeleteOrder(order.sessionId) }
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun OrderCard(
    order: FoodOrderRecord,
    onTrack: () -> Unit,
    onContinueCheckout: (() -> Unit)?,
    onOpenTrackingUrl: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        order.displayTitle,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.sharedText("food-order-merchant-${order.sessionId}"),
                    )
                    val modeText =
                        if (order.isDelivery) {
                            stringResource(R.string.delivery)
                        } else {
                            stringResource(R.string.pickup)
                        }
                    val subtitle =
                        listOfNotNull(
                            order.label.ifBlank { null },
                            modeText,
                            order.eta?.takeIf { it.isNotBlank() && !order.isTerminal },
                        ).joinToString(" · ")
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OrdersScreenSection(order.stage.label)
                if (onDelete != null) {
                    val removeLabel = stringResource(R.string.remove_pending_order)
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.semantics { contentDescription = removeLabel },
                    ) {
                        IconDelete(tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (order.items.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                order.items.forEach { item ->
                    Text(
                        "${item.quantity}x ${item.title}",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (order.totalCents > 0L) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.total),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        MoneyFormat.formatCents(order.totalCents),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onContinueCheckout != null) {
                    Button(onClick = onContinueCheckout) {
                        Text(stringResource(R.string.continue_checkout))
                    }
                }
                if (onOpenTrackingUrl != null) {
                    Button(onClick = onOpenTrackingUrl) {
                        Text(stringResource(R.string.open_live_tracking))
                    }
                }
                OutlinedButton(onClick = onTrack) {
                    Text(stringResource(R.string.track_order))
                }
            }
        }
    }
}
