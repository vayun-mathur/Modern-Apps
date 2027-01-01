package com.vayunmathur.wallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.IconStore
import com.vayunmathur.library.ui.IconVerify
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.ui.WalletLoadingScreen
import com.vayunmathur.wallet.ui.walletIdentityEntries
import com.vayunmathur.wallet.ui.walletPrimaryTabEntries
import com.vayunmathur.wallet.ui.walletSecondaryEntries

@Composable
fun Navigation(viewModel: WalletViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, { Route.PassList })
    val allPasses by viewModel.passes.collectAsStateWithLifecycle()
    val importRequests by viewModel.importRequests.collectAsStateWithLifecycle()
    val openPassId by viewModel.openPassId.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(openPassId, hasLoaded, allPasses) {
        viewModel.resolveOpenPass(hasLoaded, allPasses) { backStack.pushOrReplace(Route.PassDetail(it)) }
    }
    LaunchedEffect(importRequests) { importRequests.firstOrNull()?.let(viewModel::consumeImport) }

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.requestImport(listOf(uri))
        }
    val launchImport = { viewModel.launchPassPicker(context, picker) }
    val tabs: List<RouteTab<Route>> =
        listOf(
            RouteTab<Route>(Route.PassList, stringResource(R.string.tab_passes)) { IconQrCode() },
            RouteTab<Route>(Route.Cards, stringResource(R.string.tab_cards)) { IconStore() },
            RouteTab<Route>(Route.Identity, stringResource(R.string.tab_identity)) { IconVerify() },
        )

    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = Route.Loading,
        loadingTabRoute = Route.PassList,
    ) {
        MainNavigation(backStack) {
            entry<Route.Loading>(metadata = LoadingPage()) { WalletLoadingScreen(onImport = launchImport) }
            walletPrimaryTabEntries(backStack, viewModel, context, launchImport)
            walletSecondaryEntries(backStack, viewModel, context)
            walletIdentityEntries(backStack, viewModel, context)
        }
    }
}
