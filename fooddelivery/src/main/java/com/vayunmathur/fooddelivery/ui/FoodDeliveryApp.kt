package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.fooddelivery.Navigation
import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.fooddelivery.platform.FoodDeliveryViewModel
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
internal fun FoodDeliveryApp(
    trackOrderSessionId: MutableState<String?>,
    openRestaurantId: MutableState<String?>,
    openCheckout: MutableState<Boolean>,
    viewModel: FoodDeliveryViewModel = viewModel(),
) {
    val context = LocalContext.current
    LaunchedEffect(viewModel) { viewModel.hydrate(context) }
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val initialExtra =
        remember {
            buildList<Route> {
                trackOrderSessionId.value?.let { add(Route.OrderTracking(it)) }
                openRestaurantId.value?.let { add(Route.Restaurant(it)) }
                if (openCheckout.value) add(Route.Checkout)
            }
        }
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Home },
            extra = initialExtra,
        )

    LaunchedEffect(trackOrderSessionId.value) {
        val id = trackOrderSessionId.value ?: return@LaunchedEffect
        val route = Route.OrderTracking(id)
        if (backStack.last() != route) backStack.add(route)
        trackOrderSessionId.value = null
    }

    LaunchedEffect(openRestaurantId.value) {
        val id = openRestaurantId.value ?: return@LaunchedEffect
        val route = Route.Restaurant(id)
        if (backStack.last() != route) backStack.add(route)
        openRestaurantId.value = null
    }

    LaunchedEffect(openCheckout.value) {
        if (!openCheckout.value) return@LaunchedEffect
        if (backStack.last() != Route.Checkout) backStack.add(Route.Checkout)
        openCheckout.value = false
    }

    Navigation(backStack = backStack, cart = viewModel.cart, hasLoaded = hasLoaded)
}
