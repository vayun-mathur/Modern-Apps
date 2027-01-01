package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps [FoodDeliveryTabs] chrome with the
 * scaffold refresh indicator until local cart, saved address, and order history hydrate.
 */
@Composable
fun FoodDeliveryLoadingScreen() {
    AppScaffold(
        topBar = {},
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
