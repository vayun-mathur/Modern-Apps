package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.OrderStore
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.notifications.OrderTrackingService
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.fooddelivery.platform.BrowserHandoff
import kotlinx.coroutines.delay

/** How often to poll `GET /food/v1/orders/{sessionId}/status` while the order is active. */
private const val POLL_MS = 15_000L

@Composable
fun OrderTrackingScreen(
    sessionId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var order by remember { mutableStateOf<FoodOrderRecord?>(null) }
    var destination by remember { mutableStateOf<SavedAddress?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(sessionId) {
        AppInit.awaitReady()
        destination = AddressStore.getDefault(context)
        order = OrderStore.getBySessionId(context, sessionId)
        OrderTrackingService.start(context, sessionId)
        while (true) {
            foodBackend()
                .getOrderStatus(sessionId)
                .onSuccess { status ->
                    val updated =
                        OrderStore.applyStatus(context, sessionId, status)
                            ?: FoodOrderRecord(
                                sessionId = sessionId,
                                orderId = status.orderId,
                                label = status.label,
                                establishmentName = status.establishmentName,
                                fulfillmentMode = status.fulfillmentMode,
                                status = status.status,
                                eta = status.eta,
                                totalCents = status.totalCents,
                                items = status.items,
                                trackingUrl = status.trackingUrl,
                            )
                    order = updated
                }
            loading = false
            val current = order
            if (current != null && current.isTerminal) break
            delay(POLL_MS)
        }
    }

    OrderTrackingContent(
        order = order,
        destination = destination,
        loading = loading,
        sessionId = sessionId,
        onBack = onBack,
        onOpenUrl = { url -> BrowserHandoff.openExternalHttps(context = context, url = url) },
    )
}
