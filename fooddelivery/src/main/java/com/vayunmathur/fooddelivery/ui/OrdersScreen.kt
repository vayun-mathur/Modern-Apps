package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesOrders
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconPackage
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.sharedText
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import java.util.Locale

@Composable
fun OrdersScreen(
    onTrackOrder: (Int) -> Unit = {},
    onRateOrder: (Order) -> Unit = {},
) {
    var isLoggedIn by remember { mutableStateOf(false) }

    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        // The saved token is restored by the background warm-up, so wait for it before
        // deciding whether this is a signed-in session.
        AppInit.awaitReady()
        isLoggedIn = BitesAuth.isLoggedIn()
        if (isLoggedIn) {
            orders = BitesOrders.getOrders()
        }
        loading = false
    }

    OrdersContent(
        orders = orders,
        loading = loading,
        isLoggedIn = isLoggedIn,
        onTrackOrder = onTrackOrder,
        onRateOrder = onRateOrder,
        onPickUp = { order ->
            scope.launch {
                val uuid = order.uuid.orEmpty()
                if (uuid.isNotBlank() && BitesOrders.pickUpOrder(uuid)) {
                    orders = BitesOrders.getOrders()
                } else {
                    AppMessages.show("Couldn't mark order picked up")
                }
            }
        },
    )
}

/** Stateless orders list for previews; [OrdersScreen] owns loading and state. */
@Composable
internal fun OrdersContent(
    orders: List<Order>,
    loading: Boolean,
    isLoggedIn: Boolean,
    onTrackOrder: (Int) -> Unit = {},
    onRateOrder: (Order) -> Unit = {},
    onPickUp: (Order) -> Unit = {},
) {
    val margin = paneContentMargin()
    AppScaffold(topBar = {}, isRefreshing = loading) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding))
        } else if (!isLoggedIn) {
            EmptyState(
                title = stringResource(R.string.sign_in_to_view_your_orders),
                message = stringResource(R.string.go_to_account_to_sign_in),
                icon = { IconPerson() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else if (orders.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_orders_yet),
                message = stringResource(R.string.your_order_history_will_appear_here),
                icon = { IconPackage() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            // uuid is the server's per-order key (every /orders/{uuid}/... endpoint is keyed by
            // it) and the id is already load-bearing as a unique lookup elsewhere
            // (OrderTrackingScreen/Service re-find an order by id in this very list), so the pair
            // identifies a row. Rows that decode without either — both fields have lenient
            // defaults — would still collide, and Compose throws on a duplicate key, so any
            // repeat gets an ordinal. Keying is worth it here because marking a pickup collected
            // replaces the whole list.
            val orderKeys =
                remember(orders) {
                    val seen = mutableMapOf<String, Int>()
                    orders.map { order ->
                        val base = "${order.uuid.orEmpty()}#${order.id}"
                        val n = (seen[base] ?: 0) + 1
                        seen[base] = n
                        if (n == 1) base else "$base~$n"
                    }
                }
            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 340.dp),
                contentPadding = PaddingValues(horizontal = margin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(padding),
            ) {
                itemsIndexed(orders, key = { index, _ -> orderKeys[index] }) { _, order ->
                    OrderCard(
                        order = order,
                        // Only in-flight deliveries have anything to track.
                        onTrack =
                            if (!order.isDone && order.isDelivery) {
                                { onTrackOrder(order.id) }
                            } else {
                                null
                            },
                        // Only finished orders can be rated; pickup orders that haven't been
                        // collected get the pick-up action instead.
                        onRate =
                            if (order.isDone && order.uuid != null) {
                                { onRateOrder(order) }
                            } else {
                                null
                            },
                        onPickUp =
                            if (!order.isDone && !order.isDelivery && order.uuid != null) {
                                { onPickUp(order) }
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }
}

private fun formatDate(
    iso: String?,
    is24Hour: Boolean,
): String {
    if (iso.isNullOrEmpty()) return ""
    return try {
        val ldt =
            LocalDateTime
                .parse(iso.substringBefore(".").substringBefore("Z"))
                .toInstant(TimeZone.UTC)
                .toLocalDateTime(TimeZone.currentSystemDefault())
        DateString.monthDayYear(ldt.date, Locale.US) + ", " +
            DateString.time(ldt.time, is24Hour = is24Hour, locale = Locale.US)
    } catch (_: IllegalArgumentException) {
        iso
    }
}

@Composable
private fun OrderCard(
    order: Order,
    onTrack: (() -> Unit)? = null,
    onRate: (() -> Unit)? = null,
    onPickUp: (() -> Unit)? = null,
) {
    val merchantName = order.merchant?.name ?: ""
    val merchantImage = order.merchant?.imageUrl ?: order.merchant?.logoUrl ?: ""
    val is24 = rememberIs24Hour()

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    if (merchantImage.isNotEmpty()) {
                        AsyncImage(
                            model = merchantImage,
                            contentDescription = null,
                            modifier = Modifier.size(36.dp).clip(CircleShape),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Column {
                        Text(
                            merchantName,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.sharedText("food-order-merchant-${order.id}"),
                        )
                        Text(
                            formatDate(order.createdAt, is24),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                OrdersScreenSection(order.displayStatus)
            }
            Spacer(Modifier.height(8.dp))
            order.orderItems.forEach { item ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${item.quantity}x ${item.name ?: ""}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.modifiers.isNotEmpty()) {
                            Text(
                                item.modifiers.mapNotNull { it.name }.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$%.2f".format(Locale.US, item.priceDollars * item.quantity),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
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
                    "$%.2f".format(Locale.US, order.displayTotal),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (onRate != null || onPickUp != null || onTrack != null) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onTrack != null) {
                        Button(onClick = onTrack) { Text(stringResource(R.string.track_order)) }
                    }
                    if (onPickUp != null) {
                        Button(onClick = onPickUp) { Text(stringResource(R.string.mark_picked_up)) }
                    }
                    if (onRate != null) {
                        OutlinedButton(onClick = onRate) { Text(stringResource(R.string.rate_order)) }
                    }
                }
            }
        }
    }
}
