package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.MerchantDetail
import com.vayunmathur.fooddelivery.data.MerchantRewards
import com.vayunmathur.fooddelivery.network.BitesCustomers
import com.vayunmathur.fooddelivery.network.BitesMerchants
import com.vayunmathur.fooddelivery.network.BitesRewards
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.launch

/** How long typing has to settle before the menu is re-filtered. */
internal const val FILTER_DEBOUNCE_MS = 150L

@Composable
fun RestaurantScreen(
    merchantId: Int,
    onBack: () -> Unit,
    onAddToCart: (CartItem) -> Unit,
    onCustomizeItem: (MenuItem, String) -> Unit = { _, _ -> },
) {
    var merchant by remember { mutableStateOf<MerchantDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var rewards by remember { mutableStateOf<MerchantRewards?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(merchantId) {
        AppInit.awaitReady()
        merchant = BitesMerchants.getMerchantDetail(merchantId)
        loading = false
        rewards = BitesRewards.getCustomerMerchantRewards().firstOrNull { it.merchantId == merchantId }
    }

    RestaurantContent(
        merchant = merchant,
        loading = loading,
        rewards = rewards,
        onJoinLoyalty = { code ->
            scope.launch {
                if (BitesCustomers.createCustomerMerchantLoyalty(code, merchantId)) {
                    rewards = BitesRewards.getCustomerMerchantRewards().firstOrNull { it.merchantId == merchantId }
                } else {
                    AppMessages.show("Couldn't join loyalty")
                }
            }
        },
        onLeaveLoyalty = {
            scope.launch {
                if (BitesCustomers.deleteCustomerMerchantLoyalty(merchantId)) {
                    rewards = BitesRewards.getCustomerMerchantRewards().firstOrNull { it.merchantId == merchantId }
                } else {
                    AppMessages.show("Couldn't leave loyalty")
                }
            }
        },
        onBack = onBack,
        onCustomizeItem = { item -> onCustomizeItem(item, merchant?.name ?: "") },
        onAddItem = { item, selectedModifiers ->
            onAddToCart(
                CartItem(
                    menuItem = item,
                    merchantId = merchantId,
                    merchantName = merchant?.name ?: "",
                    selectedModifiers = selectedModifiers,
                ),
            )
        },
    )
}
