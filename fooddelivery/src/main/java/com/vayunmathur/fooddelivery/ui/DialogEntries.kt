@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.fooddelivery.ui

import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.res.stringResource
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.Route
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.fooddelivery.platform.canAddFromSameEstablishment
import com.vayunmathur.fooddelivery.ui.dialogs.ModifierDialog
import com.vayunmathur.fooddelivery.ui.dialogs.PendingCartDialog
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import kotlin.uuid.Uuid

/**
 * Dialog destinations for `:fooddelivery`: every dialog is a [Route] with `DialogPage()`
 * metadata and its identity in route arguments.
 */
internal fun EntryProviderScope<Route>.dialogEntries(
    backStack: NavBackStack<Route>,
    cart: SnapshotStateList<CartItem>,
    context: Context,
) {
    entry<Route.ModifierPickerDialog>(metadata = DialogPage()) { route ->
        var groups by remember(route.dish.id) { mutableStateOf(route.dish.modifierGroups) }
        var loadingModifiers by remember(route.dish.id) {
            mutableStateOf(route.dish.modifierGroups.isEmpty() && route.dish.hasModifiers)
        }
        var loadError by remember(route.dish.id) { mutableStateOf<String?>(null) }

        LaunchedEffect(route.establishmentId, route.dish.id) {
            if (groups.isEmpty() && route.dish.hasModifiers) {
                AppInit.awaitReady()
                foodBackend()
                    .getDishModifiers(route.establishmentId, route.dish.id)
                    .onSuccess { response -> groups = response.groups }
                    .onFailure { error -> loadError = error.message }
                loadingModifiers = false
            }
        }

        ModifierDialog(
            dish = route.dish.copy(modifierGroups = groups),
            initialSelection = route.initialSelection,
            initialNote = route.initialNote,
            loadingModifiers = loadingModifiers,
            errorMessage = loadError,
            confirmLabel =
                if (route.cartIndex >= 0) {
                    stringResource(R.string.save_changes)
                } else {
                    null
                },
            onDismiss = { backStack.pop() },
            onConfirm = { selected, note ->
                backStack.pop()
                val hydratedDish = route.dish.copy(modifierGroups = groups)
                if (route.cartIndex >= 0) {
                    val index = route.cartIndex
                    if (index in cart.indices) {
                        cart[index] =
                            cart[index].copy(
                                dish = hydratedDish,
                                selectedModifiers = selected,
                                note = note.trim(),
                            )
                        CartStore.save(context, cart)
                    }
                } else {
                    val item =
                        CartItem(
                            dish = hydratedDish,
                            establishmentId = route.establishmentId,
                            establishmentName = route.establishmentName,
                            selectedModifiers = selected,
                            note = note.trim(),
                            lineId = Uuid.random().toString(),
                        )
                    if (cart.canAddFromSameEstablishment(item)) {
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
            currentName = cart.firstOrNull()?.establishmentName.orEmpty(),
            newName = route.item.establishmentName,
            onDismiss = { backStack.pop() },
            onConfirm = {
                cart.clear()
                cart.add(route.item)
                CartStore.save(context, cart)
                backStack.pop()
            },
        )
    }
}
