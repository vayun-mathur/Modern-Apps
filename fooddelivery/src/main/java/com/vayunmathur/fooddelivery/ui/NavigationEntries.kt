package com.vayunmathur.fooddelivery.ui

import android.content.Context
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.platform.canAddFromSameMerchant
import com.vayunmathur.fooddelivery.platform.pushDetail
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage

/**
 * The five bottom-nav tabs as sibling routes (see the route-backed
 * [com.vayunmathur.library.ui.TabbedPagerScaffold] overload). Selecting a tab resets the back stack to
 * that tab's route; each tab entry renders this scaffold with its own screen
 * as content, so detail routes (Restaurant, Checkout, OrderTracking) pushed
 * over a tab keep the tab as their list pane on wide layouts. Per-tab
 * `rememberSaveable` state lives in each route's navigation entry.
 */
internal fun EntryProviderScope<Route>.tabEntries(
    backStack: NavBackStack<Route>,
    cart: SnapshotStateList<CartItem>,
    context: Context,
    hasLoaded: Boolean,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        FoodDeliveryTabs(backStack) { FoodDeliveryLoadingScreen() }
    }
    entry<Route.Home>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            HomeScreen(onMerchantClick = { id -> backStack.pushDetail(Route.Restaurant(id)) })
        }
    }
    entry<Route.Cart>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            CartScreen(
                items = cart,
                onRemoveItem = {
                    cart.removeAt(it)
                    CartStore.save(context, cart)
                },
                onCheckout = { backStack.add(Route.Checkout) },
                onEditModifiers = { index, item ->
                    backStack.add(
                        Route.ModifierPickerDialog(
                            item = item.menuItem,
                            merchantName = item.merchantName,
                            initialSelection = item.selectedModifiers,
                            cartIndex = index,
                        ),
                    )
                },
                loading = !hasLoaded,
            )
        }
    }
    entry<Route.Deals>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            DealsScreen(onMerchantClick = { id -> backStack.pushDetail(Route.Restaurant(id)) })
        }
    }
    entry<Route.Orders>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            OrdersScreen(
                onTrackOrder = { id -> backStack.pushDetail(Route.OrderTracking(id)) },
                onRateOrder = { order ->
                    backStack.add(Route.OrderFeedbackDialog(order.id, order.uuid))
                },
            )
        }
    }
    entry<Route.Account>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            AccountScreen(
                onEditProfile = { customer -> backStack.add(Route.EditProfileDialog(customer)) },
                onDeleteAccountRequest = { backStack.add(Route.DeleteAccountDialog) },
            )
        }
    }
}

/** The pushed (non-tab) destinations: restaurant, checkout, tracking, verification. */
internal fun EntryProviderScope<Route>.detailEntries(
    backStack: NavBackStack<Route>,
    cart: SnapshotStateList<CartItem>,
    context: Context,
) {
    entry<Route.Restaurant>(metadata = ListDetailPage() + MorphPage()) { route ->
        RestaurantScreen(
            merchantId = route.id,
            onBack = { backStack.pop() },
            onAddToCart = { item ->
                if (cart.canAddFromSameMerchant(item)) {
                    cart.add(item)
                    CartStore.save(context, cart)
                } else {
                    backStack.add(Route.PendingCartDialog(item))
                }
            },
            onCustomizeItem = { item, merchantName ->
                backStack.add(
                    Route.ModifierPickerDialog(item = item, merchantName = merchantName),
                )
            },
        )
    }
    // Checkout is a flow step, not a detail of the tab list.
    entry<Route.Checkout>(metadata = ListDetailPage()) {
        CheckoutScreen(
            items = cart,
            onBack = { backStack.pop() },
            onOrderPlaced = {
                backStack.reset(Route.Orders)
            },
            onOrderCompleted = {
                cart.clear()
                CartStore.clear(context)
            },
        )
    }
    // The brief keeps order-tracking full-screen custom; metadata still marks it a detail
    // so medium widths show it two-pane instead of covering the list.
    entry<Route.OrderTracking>(metadata = ListDetailPage() + MorphPage()) { route ->
        OrderTrackingScreen(orderId = route.orderId, onBack = { backStack.pop() })
    }
    entry<Route.EmailVerification>(metadata = ListDetailPage()) { route ->
        EmailVerificationScreen(
            customerId = route.customerId,
            token = route.token,
            onDone = { backStack.pop() },
        )
    }
    dialogEntries(backStack, cart, context)
}
