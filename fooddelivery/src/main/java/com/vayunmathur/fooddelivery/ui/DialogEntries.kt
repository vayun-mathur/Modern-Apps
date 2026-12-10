package com.vayunmathur.fooddelivery.ui

import android.content.Context
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.FeedbackRequest
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesCustomers
import com.vayunmathur.fooddelivery.network.BitesOrders
import com.vayunmathur.fooddelivery.platform.canAddFromSameMerchant
import com.vayunmathur.fooddelivery.ui.dialogs.DeleteAccountDialog
import com.vayunmathur.fooddelivery.ui.dialogs.EditProfileDialog
import com.vayunmathur.fooddelivery.ui.dialogs.ModifierDialog
import com.vayunmathur.fooddelivery.ui.dialogs.OrderFeedbackDialog
import com.vayunmathur.fooddelivery.ui.dialogs.PendingCartDialog
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch

/** Result key: the account profile was saved; the saved [Customer] is the result. */
const val RESULT_PROFILE_UPDATED = "fooddelivery.profile-updated"

/** Result key: the account was deleted; the account screen must sign out locally. */
const val RESULT_ACCOUNT_DELETED = "fooddelivery.account-deleted"

// Same prefs the account screen and AppInit use for the persisted token.
private const val PREFS_NAME = "fooddelivery_prefs"
private const val KEY_TOKEN = "token_json"

/**
 * Dialog destinations for fooddelivery: every dialog is a [Route] with
 * `DialogPage()` metadata, its identity in the route arguments, never
 * `show…` / pending-target state in the screen that asked. Hosts perform the
 * side effects here and report back through the result registry.
 */
internal fun EntryProviderScope<Route>.dialogEntries(
    backStack: NavBackStack<Route>,
    cart: androidx.compose.runtime.snapshots.SnapshotStateList<CartItem>,
    context: Context,
) {
    entry<Route.EditProfileDialog>(metadata = DialogPage()) { route ->
        val scope = rememberCoroutineScope()
        val registry = LocalNavResultRegistry.current
        EditProfileDialog(
            customer = route.customer,
            onDismiss = { backStack.pop() },
            onSave = { updated ->
                scope.launch {
                    val saved = BitesCustomers.createOrUpdateCustomer(updated)
                    if (saved != null) {
                        registry.dispatchResult(RESULT_PROFILE_UPDATED, saved)
                        backStack.pop()
                    } else {
                        AppMessages.show("Couldn't update profile")
                    }
                }
            },
        )
    }
    entry<Route.DeleteAccountDialog>(metadata = DialogPage()) {
        val scope = rememberCoroutineScope()
        val registry = LocalNavResultRegistry.current
        DeleteAccountDialog(
            onDismiss = { backStack.pop() },
            onConfirm = {
                scope.launch {
                    if (BitesCustomers.deleteCustomer()) {
                        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit { remove(KEY_TOKEN) }
                        BitesAuth.clearToken()
                        registry.dispatchResult(RESULT_ACCOUNT_DELETED, true)
                        backStack.pop()
                    } else {
                        AppMessages.show("Couldn't delete account")
                    }
                }
            },
        )
    }
    entry<Route.ModifierPickerDialog>(metadata = DialogPage()) { route ->
        ModifierDialog(
            item = route.item,
            initialSelection = route.initialSelection,
            confirmLabel = if (route.cartIndex >= 0) {
                stringResource(R.string.save_changes)
            } else {
                null
            },
            onDismiss = { backStack.pop() },
            onConfirm = { selected ->
                backStack.pop()
                if (route.cartIndex >= 0) {
                    val index = route.cartIndex
                    if (index in cart.indices) {
                        cart[index] = cart[index].copy(selectedModifiers = selected)
                        CartStore.save(context, cart)
                    }
                } else {
                    val item = CartItem(
                        menuItem = route.item,
                        merchantId = route.item.merchantId,
                        merchantName = route.merchantName,
                        selectedModifiers = selected,
                    )
                    if (cart.canAddFromSameMerchant(item)) {
                        cart.add(item)
                        CartStore.save(context, cart)
                    } else {
                        backStack.add(Route.PendingCartDialog(item))
                    }
                }
            },
        )
    }
    entry<Route.PendingCartDialog>(metadata = DialogPage()) { route ->
        PendingCartDialog(
            currentName = cart.firstOrNull()?.merchantName?.ifBlank { "another restaurant" }
                ?: "another restaurant",
            newName = route.item.merchantName.ifBlank { "a different restaurant" },
            onDismiss = { backStack.pop() },
            onConfirm = {
                cart.clear()
                cart.add(route.item)
                CartStore.save(context, cart)
                backStack.pop()
            },
        )
    }
    entry<Route.OrderFeedbackDialog>(metadata = DialogPage()) { route ->
        val scope = rememberCoroutineScope()
        OrderFeedbackDialog(
            onDismiss = { backStack.pop() },
            onSubmit = { rating, note, extraTipCents ->
                scope.launch {
                    val submitted = route.orderUuid?.let {
                        BitesOrders.submitFeedback(
                            it,
                            FeedbackRequest(
                                orderId = route.orderId,
                                rating = rating,
                                feedback = note.ifBlank { null },
                                tips = extraTipCents,
                            ),
                        )
                    } == true
                    // Only dismiss on success: closing unconditionally made a failed
                    // submit look exactly like a delivered rating.
                    if (submitted) {
                        backStack.pop()
                    } else {
                        AppMessages.show("Couldn't submit rating")
                    }
                }
            },
        )
    }
}
