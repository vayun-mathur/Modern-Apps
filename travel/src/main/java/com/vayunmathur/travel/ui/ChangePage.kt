package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.network.ChangeOfferDto
import com.vayunmathur.travel.network.SliceDto
import com.vayunmathur.travel.platform.ChangeActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.confirmChange
import com.vayunmathur.travel.platform.loadBookingDetail
import com.vayunmathur.travel.platform.priceChange
import com.vayunmathur.travel.platform.requestChange
import com.vayunmathur.travel.platform.resetChange

/** Binds [TravelViewModel] and the back stack to the stateless [ChangeScreen]. */
@Composable
fun ChangePage(
    backStack: NavBackStack<Route>,
    viewModel: TravelViewModel,
    route: Route.Change,
) {
    val detail by viewModel.orderDetail.collectAsStateWithLifecycle()
    val change by viewModel.change.collectAsStateWithLifecycle()

    LaunchedEffect(route.orderId) {
        viewModel.resetChange()
        viewModel.loadBookingDetail(route.orderId)
    }

    val actions = remember(viewModel, backStack, route.orderId) {
        object : ChangeActions {
            override fun requestChange(slice: SliceDto, newDate: String) {
                viewModel.requestChange(
                    orderId = route.orderId,
                    removeSliceId = slice.id,
                    origin = slice.origin,
                    destination = slice.destination,
                    newDate = newDate,
                    cabin = "",
                )
            }

            override fun priceChange(offer: ChangeOfferDto) = viewModel.priceChange(route.orderId, offer.id)
            override fun confirmChange(offer: ChangeOfferDto) = viewModel.confirmChange(route.orderId, offer.id)
            override fun done() {
                viewModel.resetChange()
                backStack.reset(Route.FlightsHome, Route.Trips)
            }

            override fun back() = backStack.pop()
        }
    }
    ChangeScreen(detail = detail, change = change, backStack = backStack, actions = actions)
}
