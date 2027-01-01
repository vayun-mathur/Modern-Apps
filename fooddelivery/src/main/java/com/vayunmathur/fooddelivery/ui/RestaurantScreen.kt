package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodEstablishmentMenuResponse
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.platform.AppInit

/** How long typing has to settle before the menu is re-filtered. */
internal const val FILTER_DEBOUNCE_MS = 150L

@Composable
fun RestaurantScreen(
    establishmentId: String,
    onBack: () -> Unit,
    onAddToCart: (CartItem) -> Unit,
    onCustomizeDish: (FoodDish, String, String) -> Unit = { _, _, _ -> },
) {
    var menu by remember { mutableStateOf<FoodEstablishmentMenuResponse?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(establishmentId, refreshNonce) {
        loading = true
        errorMessage = null
        AppInit.awaitReady()
        foodBackend()
            .getEstablishment(establishmentId)
            .onSuccess { menu = it }
            .onFailure { errorMessage = it.message }
        loading = false
    }

    RestaurantContent(
        menu = menu,
        loading = loading,
        errorMessage = errorMessage,
        onBack = onBack,
        onRefresh = { refreshNonce++ },
        onCustomizeDish = { dish ->
            onCustomizeDish(dish, establishmentId, menu?.establishment?.name.orEmpty())
        },
        onAddDish = { dish ->
            onAddToCart(
                CartItem(
                    dish = dish,
                    establishmentId = establishmentId,
                    establishmentName = menu?.establishment?.name.orEmpty(),
                ),
            )
        },
    )
}
