package com.vayunmathur.fooddelivery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.ui.detailEntries
import com.vayunmathur.fooddelivery.ui.tabEntries
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack

@Composable
fun Navigation(
    backStack: NavBackStack<Route>,
    cart: SnapshotStateList<CartItem>,
    hasLoaded: Boolean = true,
) {
    val context = LocalContext.current
    MainNavigation(backStack) {
        tabEntries(backStack, cart, context, hasLoaded)
        detailEntries(backStack, cart, context)
    }
}
