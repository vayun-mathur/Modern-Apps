package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.domain.Pkpass
import com.vayunmathur.travel.domain.isCheckoutUnexpired
import com.vayunmathur.travel.platform.OrderDetailActions
import com.vayunmathur.travel.platform.OrderDetailUiState
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.WalletPassResult
import com.vayunmathur.travel.platform.acceptNewPrice
import com.vayunmathur.travel.platform.exportWalletPass
import com.vayunmathur.travel.platform.loadBookingDetail
import com.vayunmathur.travel.platform.refreshBookingDetail
import kotlinx.coroutines.launch

/** Binds [TravelViewModel] and the back stack to the stateless [OrderDetailScreen]. */
@Composable
fun OrderDetailPage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.OrderDetail,
) {
    val state by viewModel.orderDetail.collectAsStateWithLifecycle()
    val trips by viewModel.bookedTrips.collectAsStateWithLifecycle()
    val checkout by viewModel.checkout.collectAsStateWithLifecycle()
    val stored = trips.find { it.orderId == route.orderId }

    LaunchedEffect(route.orderId) {
        viewModel.loadBookingDetail(route.orderId)
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val walletOpened = stringResource(R.string.wallet_pass_opened)
    val walletShared = stringResource(R.string.wallet_pass_shared)
    val walletFailed = stringResource(R.string.wallet_pass_failed)
    val actions = remember(viewModel, backStack, route, stored, state.order, context, scope) {
        object : OrderDetailActions {
            override fun refresh() = viewModel.refreshBookingDetail(route.orderId)
            override fun addToWallet() {
                val current = stored ?: return
                val order = state.order
                scope.launch {
                    when (exportWalletPass(context, current, order)) {
                        WalletPassResult.OPENED -> messenger.show(walletOpened)
                        WalletPassResult.SHARED -> messenger.show(walletShared)
                        else -> messenger.show(walletFailed)
                    }
                }
            }
            // The confirmation screen owns the in-app payment sheet and polling.
            override fun completePayment() {
                backStack.add(Route.Confirmation(route.orderId))
            }
            override fun acceptNewPrice() = viewModel.acceptNewPrice()
            override fun openChange(orderId: String) = backStack.add(Route.Change(route.orderId.ifBlank { orderId }))
            override fun openCancel(orderId: String) = backStack.add(Route.Cancel(route.orderId.ifBlank { orderId }))
            override fun back() = backStack.pop()
        }
    }

    OrderDetailScreen(
        state = OrderDetailUiState(
            loading = state.loading,
            error = state.error,
            order = state.order,
            refreshing = state.loading,
            checkout = checkout,
            walletEligible = stored?.let { Pkpass.isEligible(it) } == true,
        ),
        pendingCheckout = stored?.status == "pending_payment" &&
            isCheckoutUnexpired(stored.checkoutExpiresAt),
        actions = actions,
    )
}
