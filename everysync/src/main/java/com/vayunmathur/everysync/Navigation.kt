package com.vayunmathur.everysync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.everysync.platform.EverySyncViewModel
import com.vayunmathur.everysync.sync.SnapshotStore.SnapshotMeta
import com.vayunmathur.everysync.ui.AccountDetailPlaceholder
import com.vayunmathur.everysync.ui.AccountDetailScreen
import com.vayunmathur.everysync.ui.AccountsScreen
import com.vayunmathur.everysync.ui.AddAccountScreen
import com.vayunmathur.everysync.ui.EverysyncLoadingScreen
import com.vayunmathur.everysync.ui.SettingsScreen
import com.vayunmathur.everysync.ui.dialogs.RestoreSnapshotDialog
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(viewModel: EverySyncViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Accounts },
        )
    // Land on settings when opened from the system App Info page.
    backStack.OpenSettingsIfRequested(Route.Settings)
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            EverysyncLoadingScreen(
                onOpenSettings = { backStack.add(Route.Settings) },
                onAddAccount = { backStack.add(Route.AddAccount) },
            )
        }
        entry<Route.Accounts>(
            metadata = ListPage(detailPlaceholder = { AccountDetailPlaceholder() }),
        ) {
            AccountsScreen(backStack, viewModel)
        }
        entry<Route.AddAccount>(metadata = DetailPage()) { AddAccountScreen(backStack, viewModel) }
        entry<Route.AccountDetail>(metadata = ListDetailPage() + MorphPage()) {
            AccountDetailScreen(backStack, viewModel, it.accountName)
        }
        entry<Route.Settings>(metadata = DetailPage()) { SettingsScreen(backStack, viewModel) }
        entry<Route.RestoreSnapshotDialog>(metadata = DialogPage()) { route ->
            RestoreSnapshotDialog(
                dayEpochMs = route.dayEpochMs,
                dataType = route.dataType,
                onDismiss = { backStack.pop() },
                onConfirm = {
                    viewModel.restoreSnapshot(
                        SnapshotMeta(
                            vaultId = route.vaultId,
                            dataType = route.dataType,
                            dayEpochMs = route.dayEpochMs,
                            recordCount = route.recordCount,
                            blobCount = route.blobCount,
                            takenAtMs = route.takenAtMs,
                        ),
                    )
                },
            )
        }
    }
}
