package com.vayunmathur.shop

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.shop.intents.ShopLaunchIntent
import com.vayunmathur.shop.intents.ShopLaunchTarget
import com.vayunmathur.shop.platform.AppInit
import com.vayunmathur.shop.platform.ShopViewModel

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    private val viewModel: ShopViewModel by viewModels()

    /**
     * Counts Orders deep-links rather than latching a flag: the notification can be
     * tapped again after the user has moved to another tab, and an unchanged flag
     * would not re-navigate. Navigation turns a new count into a direct
     * `backStack.reset(Route.Orders)` (and into the start route on a cold start).
     */
    private var ordersRequest by mutableIntStateOf(0)

    /** Counts `shop://cart` handoffs, sequenced like [ordersRequest]. */
    private var cartRequest by mutableIntStateOf(0)

    /** Latest merchant link to open, sequenced so re-delivering the same URL re-navigates. */
    private var linkRequest by mutableStateOf<Pair<Int, String>?>(null)
    private var linkSequence = 0

    override fun onCreateBeforeContent() {
        // Trust-bundle warm-up off the main thread; screens await AppInit.awaitReady().
        AppInit.start(this)
        // The ViewModel outlives configuration changes, which re-deliver the launch intent.
        if (!viewModel.launchLinkHandled) {
            viewModel.launchLinkHandled = true
            handleLink(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    private fun handleLink(intent: Intent?) {
        when (val target = ShopLaunchIntent.parse(intent)) {
            ShopLaunchTarget.Orders -> ordersRequest++
            ShopLaunchTarget.Cart -> cartRequest++
            is ShopLaunchTarget.MerchantUrl -> linkRequest = ++linkSequence to target.url
            null -> Unit
        }
    }

    /** Shared constants and helpers for MainActivity. */
    companion object {
        const val ACTION_SHOW_ORDERS = ShopLaunchIntent.ACTION_SHOW_ORDERS
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(
                viewModel,
                ordersRequest = ordersRequest,
                cartRequest = cartRequest,
                linkRequest = linkRequest,
            )
        }
    }
}
