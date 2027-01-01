package com.vayunmathur.wallet.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.wallet.Route
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.platform.IdentityDetailActions
import com.vayunmathur.wallet.platform.IdentityDetailUiState
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.ui.dialogs.ChooseIdentityTypeDialog
import com.vayunmathur.wallet.ui.dialogs.CountryPickerDialog
import com.vayunmathur.wallet.ui.dialogs.DeleteIdentityDialog
import com.vayunmathur.wallet.ui.dialogs.WalletDatePickerDialog
import kotlinx.coroutines.launch

/** Registers Identity detail/editor routes plus shared structured DatePicker & CountryPicker dialogs. */
internal fun EntryProviderScope<Route>.walletIdentityEntries(
    backStack: NavBackStack<Route>,
    viewModel: WalletViewModel,
    context: Context,
) {
    entry<Route.IdentityDetail>(metadata = ListDetailPage()) { route ->
        val doc by viewModel.identity.documentFlow(route.documentId).collectAsStateWithLifecycle(null)
        val lockEnabled by viewModel.identity.lockEnabled.collectAsStateWithLifecycle()
        IdentityDetailScreen(
            state = IdentityDetailUiState(document = doc, lockEnabled = lockEnabled),
            actions =
                IdentityDetailActions(
                    onNavigateBack = backStack::pop,
                    onEdit = { current ->
                        backStack.add(
                            Route.EditIdentityDocument(documentId = current.id, documentType = current.type),
                        )
                    },
                    onDelete = { current -> backStack.add(Route.DeleteIdentityDocument(current.id)) },
                    onTogglePin = viewModel.identity::togglePin,
                    onLockNow = {
                        viewModel.identity.setUnlocked(false)
                        backStack.pop()
                    },
                    onCopyValue = { label, value -> viewModel.copyValue(context, label, value) },
                    resolvePhotoFile = viewModel.identity::photoFile,
                ),
        )
    }
    entry<Route.EditIdentityDocument>(metadata = DetailPage()) { route ->
        val existing =
            if (route.documentId != null) {
                viewModel.identity
                    .documentFlow(route.documentId)
                    .collectAsStateWithLifecycle(null)
                    .value
            } else {
                null
            }
        val prefill =
            remember(route.prefillFromAamva, route.documentId) {
                if (route.prefillFromAamva) viewModel.identity.consumePendingAamvaLicense() else null
            }
        val docType = IdentityDocumentType.fromStorage(existing?.type ?: route.documentType)
        IdentityEditorScreen(
            existingDocument = existing,
            documentType = docType,
            prefillFields = prefill,
            actions =
                IdentityEditorActions(
                    onNavigateBack = backStack::pop,
                    onSave = { draft ->
                        viewModel.identity.saveDocument(draft) { savedId ->
                            backStack.pop()
                            backStack.pushOrReplace(Route.IdentityDetail(savedId))
                        }
                    },
                    onPickDate = { resultKey, initialIso ->
                        backStack.add(Route.WalletDatePickerDialog(resultKey = resultKey, initialIsoDate = initialIso))
                    },
                    onPickCountry = { resultKey, currentCode ->
                        backStack.add(Route.CountryPickerDialog(resultKey = resultKey, selectedCode = currentCode))
                    },
                    onImportPhoto = viewModel.identity::importPrivatePhoto,
                    onScanDriversLicense =
                        if (docType == IdentityDocumentType.DRIVERS_LICENSE) {
                            { backStack.add(Route.ScanBarcode(preferIdentityLicense = true)) }
                        } else {
                            null
                        },
                ),
        )
    }
    entry<Route.DeleteIdentityDocument>(metadata = DialogPage()) { route ->
        val doc by viewModel.identity.documentFlow(route.documentId).collectAsStateWithLifecycle(null)
        DeleteIdentityDialog(
            document = doc,
            onConfirm = { current ->
                viewModel.identity.deleteDocument(current)
                backStack.pop()
                if (backStack.backStack.lastOrNull() == Route.IdentityDetail(current.id)) backStack.pop()
            },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.ChooseIdentityTypeDialog>(metadata = DialogPage()) {
        ChooseIdentityTypeDialog(
            onSelectType = { type ->
                backStack.pop()
                backStack.add(Route.EditIdentityDocument(documentType = type.name))
            },
            onScanDriversLicense = {
                backStack.pop()
                backStack.add(Route.ScanBarcode(preferIdentityLicense = true))
            },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.WalletDatePickerDialog>(metadata = DialogPage()) { route ->
        val registry = LocalNavResultRegistry.current
        val scope = rememberCoroutineScope()
        WalletDatePickerDialog(
            initialIsoDate = route.initialIsoDate,
            allowClear = route.allowClear,
            onSelectIsoDate = { iso ->
                scope.launch { registry.dispatchResult(route.resultKey, iso) }
                backStack.pop()
            },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.CountryPickerDialog>(metadata = DialogPage()) { route ->
        val registry = LocalNavResultRegistry.current
        val scope = rememberCoroutineScope()
        CountryPickerDialog(
            selectedCode = route.selectedCode,
            onSelectCode = { code ->
                scope.launch { registry.dispatchResult(route.resultKey, code) }
                backStack.pop()
            },
            onDismiss = backStack::pop,
        )
    }
}
