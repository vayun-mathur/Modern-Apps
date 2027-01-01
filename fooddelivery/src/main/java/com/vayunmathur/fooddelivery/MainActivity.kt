package com.vayunmathur.fooddelivery

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.fooddelivery.platform.isCheckoutDeepLink
import com.vayunmathur.fooddelivery.platform.restaurantIdOrNull
import com.vayunmathur.fooddelivery.platform.trackOrderSessionIdOrNull
import com.vayunmathur.fooddelivery.ui.FoodDeliveryApp
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost

/** Entry activity that initializes app state and routes notification and deep-link intents into the UI. */
class MainActivity : MaActivity() {
    // The order session to open on the tracking screen, set from a notification tap.
    private val trackOrderSessionId = mutableStateOf<String?>(null)

    // An establishment to open, set from a fooddelivery://restaurant/<id> deep link.
    private val openRestaurantId = mutableStateOf<String?>(null)

    // fooddelivery://checkout — assistant handoff opening Checkout for the current cart.
    private val openCheckout = mutableStateOf(false)

    override fun onCreateBeforeContent() {
        AppInit.start(this)
        trackOrderSessionId.value = intent.trackOrderSessionIdOrNull()
        openRestaurantId.value = intent.restaurantIdOrNull()
        openCheckout.value = intent.isCheckoutDeepLink()
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            FoodDeliveryApp(trackOrderSessionId, openRestaurantId, openCheckout)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.trackOrderSessionIdOrNull()?.let { trackOrderSessionId.value = it }
        intent.restaurantIdOrNull()?.let { openRestaurantId.value = it }
        if (intent.isCheckoutDeepLink()) openCheckout.value = true
    }
}
