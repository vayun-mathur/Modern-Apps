package com.vayunmathur.wallet.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.wallet.Route
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import com.vayunmathur.wallet.platform.BarcodeScanResolution
import com.vayunmathur.wallet.platform.FlightRefreshUiState
import com.vayunmathur.wallet.platform.PassDetailActions
import com.vayunmathur.wallet.platform.PassDetailUiState
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.ui.dialogs.BarcodeZoomDialog
import com.vayunmathur.wallet.ui.dialogs.EditPassNotesDialog
import com.vayunmathur.wallet.ui.dialogs.PasteBarcodeDialog

/** Registers pass/card detail, scanner, structured card editor, and pass dialog routes. */
internal fun EntryProviderScope<Route>.walletSecondaryEntries(
    backStack: NavBackStack<Route>,
    viewModel: WalletViewModel,
    context: Context,
) {
    val handleDecoded: (String, WalletBarcodeFormat) -> Unit = { rawText, format ->
        viewModel.handleScannedBarcode(rawText = rawText, format = format) { resolution ->
            popScannerRoutes(backStack)
            when (resolution) {
                is BarcodeScanResolution.BoardingPassSaved ->
                    backStack.pushOrReplace(Route.PassDetail(resolution.passId))
                is BarcodeScanResolution.DriversLicenseDetected ->
                    backStack.add(
                        Route.EditIdentityDocument(
                            documentType = IdentityDocumentType.DRIVERS_LICENSE.name,
                            prefillFromAamva = true,
                        ),
                    )
                is BarcodeScanResolution.CardBarcode ->
                    backStack.add(
                        Route.EditLoyaltyCard(
                            initialBarcode = resolution.code,
                            initialFormat = resolution.format.storageCode,
                        ),
                    )
            }
        }
    }

    entry<Route.PassDetail>(metadata = ListDetailPage()) { route ->
        val pass by viewModel.passFlow(route.passId).collectAsStateWithLifecycle(null)
        val catalog by viewModel.catalog.collectAsStateWithLifecycle()
        val autoMaxBrightness by viewModel.autoMaxBrightness.collectAsStateWithLifecycle()
        val flightRefreshMap by viewModel.flightRefreshByPassId.collectAsStateWithLifecycle()
        PassDetailScreen(
            state =
                PassDetailUiState(
                    pass = pass,
                    autoMaxBrightness = autoMaxBrightness,
                    catalog = catalog,
                    flightRefresh = flightRefreshMap[route.passId] ?: FlightRefreshUiState(),
                    cachedFlightStatus = pass?.flightStatusJson?.let(viewModel::decodeFlightStatus),
                ),
            actions =
                PassDetailActions(
                    decodeFields = viewModel::decodeFields,
                    onNavigateBack = backStack::pop,
                    onShare = { current -> viewModel.sharePass(context, current) },
                    onDelete = { current -> backStack.add(Route.DeletePass(current.id)) },
                    onTogglePin = viewModel::togglePin,
                    onZoomBarcode = { current -> backStack.add(Route.BarcodeZoom(current.id)) },
                    onEditLoyaltyCard = { current -> backStack.add(Route.EditLoyaltyCard(passId = current.id)) },
                    onEditNotes = { current -> backStack.add(Route.EditPassNotes(current.id)) },
                    onDuplicate = { current ->
                        viewModel.duplicatePass(current) { newId ->
                            backStack.pushOrReplace(Route.PassDetail(newId))
                        }
                    },
                    onToggleAutoBrightness = viewModel::setAutoMaxBrightness,
                    onRefreshFlightStatus = viewModel::refreshFlightStatus,
                    onCopyValue = { label, value -> viewModel.copyValue(context, label, value) },
                ),
        )
    }
    entry<Route.DeletePass>(metadata = DialogPage()) { route ->
        val pass by viewModel.passFlow(route.passId).collectAsStateWithLifecycle(null)
        DeletePassDialog(
            pass = pass,
            onConfirm = { current ->
                viewModel.deletePass(current)
                backStack.pop()
                if (backStack.backStack.lastOrNull() == Route.PassDetail(current.id)) backStack.pop()
            },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.ScanBarcode>(metadata = DetailPage()) {
        BarcodeScannerScreen(
            onNavigateBack = backStack::pop,
            onResult = { scanned -> handleDecoded(scanned.rawText, scanned.format) },
            onPasteCode = { backStack.add(Route.PasteBarcodeDialog) },
        )
    }
    entry<Route.EditLoyaltyCard>(metadata = DetailPage()) { route ->
        val existing =
            if (route.passId != null) {
                viewModel.passFlow(route.passId).collectAsStateWithLifecycle(null).value
            } else {
                null
            }
        LoyaltyCardEditorScreen(
            existingPass = existing,
            initialBarcode = route.initialBarcode,
            initialFormat = route.initialFormat,
            initialCategory = route.initialCategory,
            onNavigateBack = backStack::pop,
            onSave = { draft ->
                viewModel.saveLoyaltyCard(draft) { savedId ->
                    backStack.pop()
                    backStack.pushOrReplace(Route.PassDetail(savedId))
                }
            },
            onScanBarcode = { backStack.add(Route.ScanBarcode()) },
            onPickDate = { resultKey, initialIso ->
                backStack.add(Route.WalletDatePickerDialog(resultKey = resultKey, initialIsoDate = initialIso))
            },
        )
    }
    entry<Route.BarcodeZoom>(metadata = DialogPage()) { route ->
        val pass by viewModel.passFlow(route.passId).collectAsStateWithLifecycle(null)
        BarcodeZoomDialog(
            pass = pass,
            onCopyCode = { label, value -> viewModel.copyValue(context, label, value) },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.EditPassNotes>(metadata = DialogPage()) { route ->
        val pass by viewModel.passFlow(route.passId).collectAsStateWithLifecycle(null)
        EditPassNotesDialog(
            pass = pass,
            onSave = { notes ->
                viewModel.saveNotes(route.passId, notes)
                backStack.pop()
            },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.PasteBarcodeDialog>(metadata = DialogPage()) {
        PasteBarcodeDialog(
            onSubmit = { raw -> handleDecoded(raw, WalletBarcodeFormat.AZTEC) },
            onDismiss = backStack::pop,
        )
    }
}

private fun popScannerRoutes(backStack: NavBackStack<Route>) {
    while (backStack.backStack.lastOrNull() is Route.PasteBarcodeDialog ||
        backStack.backStack.lastOrNull() is Route.ScanBarcode
    ) {
        backStack.pop()
    }
}
