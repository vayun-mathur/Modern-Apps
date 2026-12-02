package com.vayunmathur.shop.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.shop.R
import com.vayunmathur.shop.platform.ShopViewModel

/**
 * Checkout history plus merchant-reported delivery tracking. The merchant's order page
 * stays the authoritative record; tracking comes from its order webhooks via the server.
 */
@Composable
fun OrdersScreen(viewModel: ShopViewModel) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val orderDeletedMessage = stringResource(R.string.order_deleted)
    OrdersContent(
        orders = viewModel.orders,
        refreshing = viewModel.refreshingTracking,
        onRefresh = { viewModel.refreshTracking(context) },
        onOpenUrl = { url -> openContinueUrl(context, url) },
        onDeleteOrder = { order ->
            viewModel.deleteOrder(order, context)
            messenger.show(orderDeletedMessage)
        },
    )
}
