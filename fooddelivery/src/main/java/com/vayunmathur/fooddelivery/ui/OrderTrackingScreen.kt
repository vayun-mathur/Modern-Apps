package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.GestureOptions
import com.vayunmathur.library.map.MapOptions
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.util.ConnectivityMonitor
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconDeliveryDining
import com.vayunmathur.library.ui.IconRestaurant
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.library.log.Log
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.fooddelivery.network.BitesOrders
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.data.OrderStage
import com.vayunmathur.fooddelivery.notifications.OrderTrackingService
import com.vayunmathur.fooddelivery.platform.AppInit
import kotlinx.coroutines.delay
import kotlin.time.Instant
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.rememberIs24Hour
import kotlin.math.max
import kotlin.math.min

/** How often to re-poll while the order is still moving. */
private const val POLL_MS = 15_000L

/**
 * Live tracking for one order: the courier's position against the restaurant and the
 * delivery address, the current stage, an ETA, and the courier's details.
 *
 * There is no per-order tracking endpoint — the reference re-reads the same
 * `/orders/past/all` list the Orders tab uses, so this polls that and re-finds the order.
 */
@Composable
fun OrderTrackingScreen(orderId: Int, onBack: () -> Unit) {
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
            Log.dev("Tracking", "order=${found?.id} stage=${found?.stage} " +
                "driver=${found?.driverPosition} eta=${found?.etaMillis}")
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
        onOpenUrl = { url -> ExternalIntents.openUrl(context, url) },
    )
}
