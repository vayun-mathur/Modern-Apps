package com.vayunmathur.wallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.ui.DeletePassDialog
import com.vayunmathur.wallet.ui.PassDetailPlaceholder
import com.vayunmathur.wallet.ui.PassDetailScreen
import com.vayunmathur.wallet.ui.PassListScreen
import com.vayunmathur.wallet.ui.WalletLoadingScreen

@Composable
fun Navigation(viewModel: WalletViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, { Route.PassList })
    val passes by viewModel.passes.collectAsStateWithLifecycle()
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
    val topRoute = backStack.backStack.lastOrNull()
    val selectedPassId = (topRoute as? Route.PassDetail)?.passId ?: (topRoute as? Route.DeletePass)?.passId
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) { WalletLoadingScreen(onImport = launchImport) }
        entry<Route.PassList>(
            metadata = ListPage(detailPlaceholder = { PassDetailPlaceholder(onImport = launchImport) }),
        ) {
            PassListScreen(
                passes = passes,
                decodeFields = viewModel::decodeFields,
                onImport = launchImport,
                onPassClick = { pass -> backStack.pushOrReplace(Route.PassDetail(pass.id)) },
                selectedPassId = selectedPassId,
            )
        }
        entry<Route.PassDetail>(metadata = ListDetailPage()) { route ->
            val pass by viewModel.passFlow(route.passId).collectAsStateWithLifecycle(null)
            PassDetailScreen(
                pass = pass,
                decodeFields = viewModel::decodeFields,
                onNavigateBack = backStack::pop,
                onShare = { current -> viewModel.sharePass(context, current) },
                onDelete = { current -> backStack.add(Route.DeletePass(current.id)) },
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
    }
}
