package com.vayunmathur.globalesim

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.vayunmathur.globalesim.platform.EsimViewModel
import com.vayunmathur.globalesim.ui.CardPaymentLaunchers
import com.vayunmathur.globalesim.ui.GlobalEsimLoadingScreen
import com.vayunmathur.globalesim.ui.HomeScreen
import com.vayunmathur.globalesim.ui.PricingScreen
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/**
 * Startup loading route plus the two bottom-nav tabs as sibling routes:
 * Purchase (your eSIM + top-ups) and Pricing (searchable per-country rates),
 * switched by resetting the back stack. ViewModel messages are shown here at
 * the host, once, rather than by each tab screen.
 */
@Composable
fun Navigation(viewModel: EsimViewModel, launchers: CardPaymentLaunchers? = null) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Purchase },
    )
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val noAppFound = stringResource(UiR.string.no_app_found)
    val message = viewModel.state.message
    LaunchedEffect(message) {
        if (message != null) {
            messenger.show(message)
            viewModel.dismissMessage()
        }
    }
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = listOf<RouteTab<Route>>(
            RouteTab(Route.Purchase, stringResource(R.string.purchase_title)) { IconSim() },
            RouteTab(Route.Pricing, stringResource(R.string.pricing_title)) { IconGlobe() },
        ),
        loadingRoute = Route.Loading,
    ) {
        MainNavigation(backStack) {
            entry<Route.Loading>(metadata = LoadingPage()) {
                GlobalEsimLoadingScreen()
            }
            entry<Route.Purchase>(metadata = SiblingPage()) {
                HomeScreen(
                    state = viewModel.state,
                    launchers = launchers,
                    onStartCardPurchase = viewModel::startCardPurchase,
                    onStartCryptoPurchase = { cents ->
                        viewModel.startCryptoPurchase(cents) { url ->
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                            } catch (_: ActivityNotFoundException) {
                                messenger.show(noAppFound)
                            }
                        }
                    },
                    onClearCryptoInvoice = viewModel::clearPendingInvoice,
                    onClaim = viewModel::claim,
                    onRefresh = viewModel::refresh,
                    onAbandonCardPurchase = { viewModel.finishCardPurchase(false) },
                )
            }
            entry<Route.Pricing>(metadata = SiblingPage()) {
                PricingScreen(state = viewModel.state, onRefresh = viewModel::refreshRates)
            }
        }
    }
}
