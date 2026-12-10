package com.vayunmathur.fooddelivery.platform

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns startup local-state hydration and the session cart for `:fooddelivery`.
 *
 * [hasLoaded] starts `false` and flips `true` once [AppInit] (trust bundle and
 * persisted auth token), [CartStore], and [AddressStore] finish their initial
 * local reads — even when the user is signed out or has no saved cart/address.
 */
class FoodDeliveryViewModel : ViewModel() {
    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial local auth, cart, and saved-address state have hydrated. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    /** Session cart lines, restored off the main thread during [hydrate]. */
    val cart: SnapshotStateList<CartItem> = mutableStateListOf()

    private var hydrationStarted = false

    fun hydrate(context: Context) {
        if (hydrationStarted) return
        hydrationStarted = true
        val appContext = context.applicationContext
        viewModelScope.launch {
            try {
                AppInit.start(appContext)
                AppInit.awaitReady()
                val savedCart = CartStore.getAll(appContext)
                if (savedCart.isNotEmpty()) {
                    val addedMeanwhile = cart.isNotEmpty()
                    cart.addAll(0, savedCart)
                    if (addedMeanwhile) CartStore.save(appContext, cart)
                }
                AddressStore.getDefault(appContext)
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    internal fun setHasLoadedForTest(loaded: Boolean) {
        _hasLoaded.value = loaded
    }
}
