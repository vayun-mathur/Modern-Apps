package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.vayunmathur.fooddelivery.BuildConfig
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.network.BitesOrders
import com.vayunmathur.fooddelivery.notifications.OrderTrackingService
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.delay

/** How often to re-poll while the order is still moving. */
private const val POLL_MS = 15_000L

private fun isWebTrackingUrl(url: String): Boolean {
    val scheme =
        url
            .trim()
            .toUri()
            .scheme
            ?.lowercase()
    return scheme == "https" || scheme == "http"
}

/**
 * Live tracking for one order: the courier's position against the restaurant and the
 * delivery address, the current stage, an ETA, and the courier's details.
 *
 * There is no per-order tracking endpoint — the reference re-reads the same
 * `/orders/past/all` list the Orders tab uses, so this polls that and re-finds the order.
 */
@Composable
fun OrderTrackingScreen(
    orderId: Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var order by remember { mutableStateOf<Order?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(orderId) {
        AppInit.awaitReady()
        // Keep the background Live Update tracker running for this order too, so tracking
        // opened from the Orders tab (or a re-opened app) is covered. Idempotent.
        OrderTrackingService.start(context, orderId)
        while (true) {
            val orders = BitesOrders.getOrdersOrNull()
            if (orders == null) {
                // Transient fetch failure: keep any already-loaded order on screen and retry.
                loading = false
                delay(POLL_MS)
                continue
            }
            val found = orders.firstOrNull { it.id == orderId }
            order = found
            if (BuildConfig.DEV_BUILD) {
                Log.dev("Tracking", "order=${found?.id} stage=${found?.stage} eta=${found?.etaMillis}")
            }
            loading = false
            // Stop polling once it's done; nothing more will change.
            if (found == null || found.isDone) break
            delay(POLL_MS)
        }
    }

    OrderTrackingContent(
        order = order,
        loading = loading,
        orderId = orderId,
        onBack = onBack,
        onCallCourier = { phone -> ExternalIntents.dial(context, phone) },
        onOpenUrl = { url ->
            if (isWebTrackingUrl(url)) {
                ExternalIntents.openUrl(context, url)
            } else {
                AppMessages.show("Invalid tracking link")
            }
        },
    )
}
