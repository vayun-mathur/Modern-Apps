package com.vayunmathur.wallet.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.Route
import com.vayunmathur.wallet.domain.CardFilter
import com.vayunmathur.wallet.domain.PassFilter
import com.vayunmathur.wallet.domain.WalletTabClassifier
import com.vayunmathur.wallet.platform.CardsListActions
import com.vayunmathur.wallet.platform.CardsListUiState
import com.vayunmathur.wallet.platform.DeviceAuthCapability
import com.vayunmathur.wallet.platform.IdentityListActions
import com.vayunmathur.wallet.platform.IdentityListUiState
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.platform.authenticateIdentityAccess
import com.vayunmathur.wallet.platform.checkDeviceAuthCapability
import com.vayunmathur.wallet.platform.findFragmentActivity

/** Registers the 3 top-level sibling tab destinations (`PassList`, `Cards`, `Identity`). */
internal fun EntryProviderScope<Route>.walletPrimaryTabEntries(
    backStack: NavBackStack<Route>,
    viewModel: WalletViewModel,
    context: Context,
    launchImport: () -> Unit,
) {
    val placeholder: @Composable () -> Unit = {
        PassDetailPlaceholder(
            onImport = launchImport,
            onScanBarcode = { backStack.add(Route.ScanBarcode()) },
            onAddLoyaltyCard = { backStack.add(Route.EditLoyaltyCard()) },
        )
    }
    passesTabEntry(backStack, viewModel, launchImport, placeholder)
    cardsTabEntry(backStack, viewModel, placeholder)
    identityTabEntry(backStack, viewModel, context, placeholder)
}

private fun EntryProviderScope<Route>.passesTabEntry(
    backStack: NavBackStack<Route>,
    viewModel: WalletViewModel,
    launchImport: () -> Unit,
    placeholder: @Composable () -> Unit,
) {
    entry<Route.PassList>(metadata = ListPage(detailPlaceholder = placeholder) + SiblingPage()) {
        val allPasses by viewModel.passes.collectAsStateWithLifecycle()
        val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
        val activeFilter by viewModel.activeFilter.collectAsStateWithLifecycle()
        val hideExpired by viewModel.hideExpired.collectAsStateWithLifecycle()
        val passTabItems =
            remember(allPasses) {
                allPasses.filterNot { WalletTabClassifier.isCardPass(it.kind, it.source, it.cardCategory) }
            }
        PassListScreen(
            state = PassListUiState(passTabItems, searchQuery, activeFilter, hideExpired, selectedPassId(backStack)),
            actions =
                PassListActions(
                    decodeFields = viewModel::decodeFields,
                    onImport = launchImport,
                    onScanBarcode = { backStack.add(Route.ScanBarcode()) },
                    onAddLoyaltyCard = { backStack.add(Route.EditLoyaltyCard()) },
                    onPassClick = { pass -> backStack.pushOrReplace(Route.PassDetail(pass.id)) },
                    onSearchQueryChange = { q -> viewModel.setPassFilters(query = q) },
                    onFilterChange = { f -> viewModel.setPassFilters(filter = f) },
                    onHideExpiredChange = { h -> viewModel.setPassFilters(hideExpired = h) },
                    onClearFilters = {
                        viewModel.setPassFilters(query = "", filter = PassFilter.ALL, hideExpired = false)
                    },
                ),
        )
    }
}

private fun EntryProviderScope<Route>.cardsTabEntry(
    backStack: NavBackStack<Route>,
    viewModel: WalletViewModel,
    placeholder: @Composable () -> Unit,
) {
    entry<Route.Cards>(metadata = ListPage(detailPlaceholder = placeholder) + SiblingPage()) {
        val allPasses by viewModel.passes.collectAsStateWithLifecycle()
        val cardsSearchQuery by viewModel.cardsSearchQuery.collectAsStateWithLifecycle()
        val activeCardFilter by viewModel.activeCardFilter.collectAsStateWithLifecycle()
        val cardTabItems =
            remember(allPasses) {
                allPasses.filter { WalletTabClassifier.isCardPass(it.kind, it.source, it.cardCategory) }
            }
        CardsListScreen(
            state = CardsListUiState(cardTabItems, cardsSearchQuery, activeCardFilter, selectedPassId(backStack)),
            actions =
                CardsListActions(
                    decodeFields = viewModel::decodeFields,
                    onCardClick = { card -> backStack.pushOrReplace(Route.PassDetail(card.id)) },
                    onScanBarcode = { backStack.add(Route.ScanBarcode()) },
                    onAddCard = { category ->
                        backStack.add(Route.EditLoyaltyCard(initialCategory = category.name))
                    },
                    onSearchQueryChange = { q -> viewModel.setCardFilters(query = q) },
                    onFilterChange = { f -> viewModel.setCardFilters(filter = f) },
                    onClearFilters = { viewModel.setCardFilters(query = "", filter = CardFilter.ALL) },
                ),
        )
    }
}

private fun EntryProviderScope<Route>.identityTabEntry(
    backStack: NavBackStack<Route>,
    viewModel: WalletViewModel,
    context: Context,
    placeholder: @Composable () -> Unit,
) {
    entry<Route.Identity>(metadata = ListPage(detailPlaceholder = placeholder) + SiblingPage()) {
        val docs by viewModel.identity.documents.collectAsStateWithLifecycle()
        val query by viewModel.identity.searchQuery.collectAsStateWithLifecycle()
        val category by viewModel.identity.activeCategory.collectAsStateWithLifecycle()
        val lockEnabled by viewModel.identity.lockEnabled.collectAsStateWithLifecycle()
        val unlocked by viewModel.identity.unlocked.collectAsStateWithLifecycle()
        val biometricTitle = stringResource(R.string.identity_biometric_title)
        val biometricSubtitle = stringResource(R.string.identity_biometric_subtitle)
        val deviceCanAuth = remember(context) { checkDeviceAuthCapability(context) == DeviceAuthCapability.AVAILABLE }
        IdentityListScreen(
            state =
                IdentityListUiState(
                    documents = docs,
                    searchQuery = query,
                    activeCategory = category,
                    lockEnabled = lockEnabled,
                    isUnlocked = unlocked || !deviceCanAuth,
                    deviceCanAuthenticate = deviceCanAuth,
                    selectedDocumentId = selectedIdentityId(backStack),
                ),
            actions =
                IdentityListActions(
                    onDocumentClick = { doc -> backStack.pushOrReplace(Route.IdentityDetail(doc.id)) },
                    onAddDocument = { backStack.add(Route.ChooseIdentityTypeDialog) },
                    onUnlockClick = {
                        val activity = context.findFragmentActivity()
                        if (!deviceCanAuth || activity == null) {
                            viewModel.identity.setUnlocked(true)
                        } else {
                            authenticateIdentityAccess(
                                activity = activity,
                                title = biometricTitle,
                                subtitle = biometricSubtitle,
                                onSuccess = { viewModel.identity.setUnlocked(true) },
                                onError = { msg -> AppMessages.show(msg) },
                            )
                        }
                    },
                    onLockNow = { viewModel.identity.setUnlocked(false) },
                    onToggleLockPreference = viewModel.identity::setLockEnabled,
                    onSearchQueryChange = viewModel.identity::setSearchQuery,
                    onCategoryChange = viewModel.identity::setCategory,
                    onClearFilters = viewModel.identity::clearFilters,
                ),
        )
    }
}

private fun selectedPassId(backStack: NavBackStack<Route>): String? =
    when (val top = backStack.backStack.lastOrNull()) {
        is Route.PassDetail -> top.passId
        is Route.DeletePass -> top.passId
        is Route.BarcodeZoom -> top.passId
        is Route.EditPassNotes -> top.passId
        else -> null
    }

private fun selectedIdentityId(backStack: NavBackStack<Route>): String? =
    when (val top = backStack.backStack.lastOrNull()) {
        is Route.IdentityDetail -> top.documentId
        is Route.DeleteIdentityDocument -> top.documentId
        else -> null
    }
