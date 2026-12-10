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
    trackOrderId: MutableState<Int?>,
    openRestaurantId: MutableState<Int?>,
    openCheckout: MutableState<Boolean>,
    verifyEmail: MutableState<Route.EmailVerification?>,
    viewModel: FoodDeliveryViewModel = viewModel(),
) {
    val context = LocalContext.current
    LaunchedEffect(viewModel) { viewModel.hydrate(context) }
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val initialExtra = remember {
        buildList<Route> {
            trackOrderId.value?.let { add(Route.OrderTracking(it)) }
            openRestaurantId.value?.let { add(Route.Restaurant(it)) }
            if (openCheckout.value) add(Route.Checkout)
            verifyEmail.value?.let { add(it) }
        }
    }
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Home },
        extra = initialExtra,
    )

    // A notification tap deep-links to that order's tracking screen.
    LaunchedEffect(trackOrderId.value) {
        val id = trackOrderId.value ?: return@LaunchedEffect
        val route = Route.OrderTracking(id)
        if (backStack.last() != route) backStack.add(route)
        trackOrderId.value = null
    }

    // A fooddelivery://restaurant/<id> deep link opens that restaurant's page.
    LaunchedEffect(openRestaurantId.value) {
        val id = openRestaurantId.value ?: return@LaunchedEffect
        val route = Route.Restaurant(id)
        if (backStack.last() != route) backStack.add(route)
        openRestaurantId.value = null
    }

    // A fooddelivery://checkout deep link opens checkout for the current cart.
    LaunchedEffect(openCheckout.value) {
        if (!openCheckout.value) return@LaunchedEffect
        if (backStack.last() != Route.Checkout) backStack.add(Route.Checkout)
        openCheckout.value = false
    }

    LaunchedEffect(verifyEmail.value) {
        val route = verifyEmail.value ?: return@LaunchedEffect
        if (backStack.last() != route) backStack.add(route)
        verifyEmail.value = null
    }

    Navigation(backStack = backStack, cart = viewModel.cart, hasLoaded = hasLoaded)
}


