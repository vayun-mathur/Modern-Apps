package com.vayunmathur.shop.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.shop.platform.ShopViewModel

/**
 * Checkout history plus merchant-reported delivery tracking. The merchant's order page
 * stays the authoritative record; tracking comes from its order webhooks via the server.
 */
@Composable
fun OrdersScreen(viewModel: ShopViewModel) {
    val context = LocalContext.current
    OrdersContent(
        orders = viewModel.orders,
        refreshing = viewModel.refreshingTracking,
        onRefresh = { viewModel.refreshTracking(context) },
        onOpenUrl = { url -> openContinueUrl(context, url) },
    )
}
