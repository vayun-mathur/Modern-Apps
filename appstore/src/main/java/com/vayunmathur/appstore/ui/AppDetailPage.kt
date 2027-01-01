package com.vayunmathur.appstore.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.loadDetail

/**
 * Binds [AppStoreViewModel] to the stateless [AppDetailScreen] for
 * [packageName] — the `Route.Detail` argument, reloaded whenever it changes
 * so a restored entry shows its own app.
 */
@Composable
fun AppDetailPage(
    viewModel: AppStoreViewModel,
    packageName: String,
    onBack: () -> Unit,
    fromDeepLink: Boolean = false,
    deepLinkSource: String? = null,
    onDismissMissing: () -> Unit = onBack,
    onOpenScreenshot: (Int) -> Unit = {},
    onOpenUninstallDialog: () -> Unit = {},
) {
    LaunchedEffect(packageName, fromDeepLink, deepLinkSource) {
        viewModel.loadDetail(
            packageName = packageName,
            fromDeepLink = fromDeepLink,
            deepLinkSource = deepLinkSource,
            onFilteredMissing = onDismissMissing,
        )
    }
    val state by viewModel.detail.collectAsState()
    AppDetailScreen(
        state = state,
        actions = viewModel,
        onBack = onBack,
        onOpenScreenshot = onOpenScreenshot,
        onOpenUninstallDialog = onOpenUninstallDialog,
    )
}
