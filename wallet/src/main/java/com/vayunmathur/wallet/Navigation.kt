package com.vayunmathur.wallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.ui.PassDetailPlaceholder
import com.vayunmathur.wallet.ui.PassListScreen
import com.vayunmathur.wallet.ui.WalletLoadingScreen
import com.vayunmathur.wallet.ui.walletSecondaryEntries

@Composable
fun Navigation(viewModel: WalletViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, { Route.PassList })
    val passes by viewModel.passes.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val activeFilter by viewModel.activeFilter.collectAsStateWithLifecycle()
    val hideExpired by viewModel.hideExpired.collectAsStateWithLifecycle()
    val importRequests by viewModel.importRequests.collectAsStateWithLifecycle()
    val openPassId by viewModel.openPassId.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(openPassId, hasLoaded, passes) {
        viewModel.resolveOpenPass(hasLoaded, passes) { backStack.pushOrReplace(Route.PassDetail(it)) }
    }
    LaunchedEffect(importRequests) { importRequests.firstOrNull()?.let(viewModel::consumeImport) }

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.requestImport(listOf(uri))
        }
    val launchImport = { viewModel.launchPassPicker(context, picker) }
    val selectedPassId =
        when (val top = backStack.backStack.lastOrNull()) {
            is Route.PassDetail -> top.passId
            is Route.DeletePass -> top.passId
            is Route.BarcodeZoom -> top.passId
            is Route.EditPassNotes -> top.passId
            else -> null
        }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) { WalletLoadingScreen(onImport = launchImport) }
        entry<Route.PassList>(
            metadata =
                ListPage(
                    detailPlaceholder = {
                        PassDetailPlaceholder(
                            onImport = launchImport,
                            onScanBarcode = { backStack.add(Route.ScanBarcode) },
                            onAddLoyaltyCard = { backStack.add(Route.EditLoyaltyCard()) },
                        )
                    },
                ),
        ) {
            PassListScreen(
                state = PassListUiState(passes, searchQuery, activeFilter, hideExpired, selectedPassId),
                actions =
                    PassListActions(
                        decodeFields = viewModel::decodeFields,
                        onImport = launchImport,
                        onScanBarcode = { backStack.add(Route.ScanBarcode) },
                        onAddLoyaltyCard = { backStack.add(Route.EditLoyaltyCard()) },
                        onPassClick = { pass -> backStack.pushOrReplace(Route.PassDetail(pass.id)) },
                        onSearchQueryChange = viewModel::setSearchQuery,
                        onFilterChange = viewModel::setFilter,
                        onHideExpiredChange = viewModel::setHideExpired,
                        onClearFilters = viewModel::clearFilters,
                    ),
            )
        }
        walletSecondaryEntries(backStack, viewModel, context)
    }
}
