@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.fooddelivery.ui

import android.content.Context
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.platform.canAddFromSameEstablishment
import com.vayunmathur.fooddelivery.platform.pushDetail
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import kotlin.uuid.Uuid

private const val MAX_LINE_QTY = 99

/** Top-level bottom-navigation tab routes plus the startup loading destination. */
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
            HomeScreen(
                onEstablishmentClick = { id -> backStack.pushDetail(Route.Restaurant(id)) },
                onOpenLocation = { backStack.reset(Route.Account) },
            )
        }
    }
    entry<Route.Cart>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            CartScreen(
                items = cart,
                onRemoveItem = { index ->
                    if (index in cart.indices) {
                        cart.removeAt(index)
                        CartStore.save(context, cart)
                    }
                },
                onQuantityChange = { index, delta ->
                    if (index in cart.indices) {
                        val nextQty = cart[index].quantity + delta
                        if (nextQty <= 0) {
                            cart.removeAt(index)
                        } else if (nextQty <= MAX_LINE_QTY) {
                            cart[index] = cart[index].copy(quantity = nextQty)
                        }
                        CartStore.save(context, cart)
                    }
                },
                onCheckout = { backStack.add(Route.Checkout) },
                onEditModifiers = { index, item ->
                    backStack.add(
                        Route.ModifierPickerDialog(
                            establishmentId = item.establishmentId,
                            establishmentName = item.establishmentName,
                            dish = item.dish,
                            initialSelection = item.selectedModifiers,
                            initialNote = item.note,
                            cartIndex = index,
                        ),
                    )
                },
                loading = !hasLoaded,
            )
        }
    }
    entry<Route.Orders>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            OrdersScreen(
                onTrackOrder = { sessionId -> backStack.pushDetail(Route.OrderTracking(sessionId)) },
            )
        }
    }
    entry<Route.Account>(metadata = ListPage() + SiblingPage()) {
        FoodDeliveryTabs(backStack) {
            AccountScreen()
        }
    }
}

/** Pushed detail destinations and dialog routes. */
internal fun EntryProviderScope<Route>.detailEntries(
    backStack: NavBackStack<Route>,
    cart: SnapshotStateList<CartItem>,
    context: Context,
) {
    entry<Route.Restaurant>(metadata = ListDetailPage() + MorphPage()) { route ->
        RestaurantScreen(
            establishmentId = route.id,
            onBack = { backStack.pop() },
            onAddToCart = { item ->
                val withId = if (item.lineId.isBlank()) item.copy(lineId = Uuid.random().toString()) else item
                if (cart.canAddFromSameEstablishment(withId)) {
                    cart.add(withId)
                    CartStore.save(context, cart)
                } else {
                    backStack.add(Route.PendingCartDialog(withId))
                }
            },
            onCustomizeDish = { dish, establishmentId, establishmentName ->
                backStack.add(
                    Route.ModifierPickerDialog(
                        establishmentId = establishmentId,
                        establishmentName = establishmentName,
                        dish = dish,
                    ),
                )
            },
        )
    }
    entry<Route.Checkout>(metadata = ListDetailPage()) {
        CheckoutScreen(
            items = cart,
            onBack = { backStack.pop() },
            onViewOrders = { backStack.reset(Route.Orders) },
            onSessionCreated = {
                cart.clear()
                CartStore.clear(context)
            },
        )
    }
    entry<Route.OrderTracking>(metadata = ListDetailPage() + MorphPage()) { route ->
        OrderTrackingScreen(sessionId = route.sessionId, onBack = { backStack.pop() })
    }
    dialogEntries(backStack, cart, context)
}
