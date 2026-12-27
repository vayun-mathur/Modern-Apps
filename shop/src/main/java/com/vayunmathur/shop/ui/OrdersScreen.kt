package com.vayunmathur.shop.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.platform.ShopViewModel

/**
 * Checkout history, merchant-reported delivery tracking, and user-added manual shipments.
 * For Shop orders the merchant's order page stays the authoritative record.
 */
@Composable
fun OrdersScreen(
    viewModel: ShopViewModel,
    onAddShipment: () -> Unit = {},
    onEditShipment: (PlacedOrder) -> Unit = {},
) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val orderDeletedMessage = stringResource(R.string.order_deleted)
    val shipmentDeletedMessage = stringResource(R.string.shipment_deleted)
    val markedDeliveredMessage = stringResource(R.string.shipment_marked_delivered)
    val trackingCopiedMessage = stringResource(R.string.tracking_copied)
    val trackingClipLabel = stringResource(R.string.tracking_number_label)
    OrdersContent(
        orders = viewModel.orders,
        refreshing = viewModel.refreshingTracking,
        onRefresh = { viewModel.refreshTracking(context) },
        onOpenUrl = { url -> openContinueUrl(context, url) },
        onDeleteOrder = { order ->
            viewModel.deleteOrder(order, context)
            messenger.show(if (order.isManualShipment) shipmentDeletedMessage else orderDeletedMessage)
        },
        onAddShipment = onAddShipment,
        onEditShipment = onEditShipment,
        onMarkDelivered = { order ->
            viewModel.markManualShipmentDelivered(order, context)
            messenger.show(markedDeliveredMessage)
        },
        onCopyTracking = { trackingNumber ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(trackingClipLabel, trackingNumber))
            messenger.show(trackingCopiedMessage)
        },
    )
}
