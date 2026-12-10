
package com.vayunmathur.wallet

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.ui.DeletePassDialog
import com.vayunmathur.wallet.ui.PassDetailScreen
import com.vayunmathur.wallet.ui.PassListScreen
import com.vayunmathur.wallet.ui.WalletLoadingScreen

@Composable
fun Navigation(viewModel: WalletViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.PassList },
    )
    val passes by viewModel.passes.collectAsStateWithLifecycle()
    val importRequests by viewModel.importRequests.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val openPassId by viewModel.openPassId.collectAsStateWithLifecycle()
    LaunchedEffect(openPassId, passes) {
        val target = openPassId ?: return@LaunchedEffect
        if (passes.any { it.id == target }) {
            backStack.add(Route.PassDetail(target))
            viewModel.consumeOpenPass()
        }
    }
    val messenger = rememberMessenger()

    LaunchedEffect(importRequests) {
        importRequests.firstOrNull()?.let { viewModel.consumeImport(it) }
    }
    LaunchedEffect(messages) {
        messages.firstOrNull()?.let { message ->
            messenger.show(message)
            viewModel.consumeMessage(message)
        }
    }

    val picker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri: Uri? -> if (uri != null) viewModel.requestImport(listOf(uri)) }
    val launchImport = {
        picker.launch(
            arrayOf("application/vnd.apple.pkpass", "application/octet-stream", "*/*"),
        )
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            WalletLoadingScreen(onImport = launchImport)
        }
        entry<Route.PassList>(metadata = ListPage()) {
            PassListScreen(
                passes = passes,
                decodeFields = viewModel::decodeFields,
                onImport = launchImport,
                onPassClick = { pass -> backStack.add(Route.PassDetail(pass.id)) },
            )
        }
        entry<Route.PassDetail>(metadata = ListDetailPage()) { route ->
            val pass by viewModel.passFlow(route.passId).collectAsStateWithLifecycle(null)
            PassDetailScreen(
                pass = pass,
                decodeFields = viewModel::decodeFields,
                onNavigateBack = { backStack.pop() },
                onShare = { current ->
                    runCatching {
                        val intent = viewModel.shareIntent(current)
                        val chooser = android.content.Intent.createChooser(intent, null)
                        chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        viewModel.getApplication<android.app.Application>().startActivity(chooser)
                    }
                },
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
                    backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
    }
}
