package com.vayunmathur.everysync.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.everysync.R
import com.vayunmathur.everysync.Route
import com.vayunmathur.everysync.platform.AccountRow
import com.vayunmathur.everysync.platform.AccountsActions
import com.vayunmathur.everysync.platform.AccountsUiState
import com.vayunmathur.everysync.platform.EverySyncViewModel
import com.vayunmathur.everysync.provider.ProviderRegistry
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconProvider
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PermissionsChecker
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.is24Hour
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import kotlin.time.Instant

/** Binds [EverySyncViewModel] and the back stack to the stateless [AccountsScreen]. */
@Composable
fun AccountsScreen(
    backStack: NavBackStack<Route>,
    viewModel: EverySyncViewModel,
) {
    val permissions =
        arrayOf(
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.WRITE_CONTACTS,
            android.Manifest.permission.READ_CALENDAR,
            android.Manifest.permission.WRITE_CALENDAR,
        )
    PermissionsChecker(permissions, stringResource(R.string.need_permissions)) {
        val accounts by viewModel.accounts.collectAsStateWithLifecycle()
        val hasLoaded by viewModel.hasLoadedAccounts.collectAsStateWithLifecycle()
        val syncing by viewModel.syncing.collectAsStateWithLifecycle()
        val selectedAccountName = (backStack.backStack.lastOrNull() as? Route.AccountDetail)?.accountName
        val context = LocalContext.current
        val actions =
            remember(viewModel, backStack) {
                object : AccountsActions {
                    override fun syncNow(accountName: String) = viewModel.syncNow(accountName)

                    override fun openAccount(accountName: String) =
                        backStack.pushOrReplace(Route.AccountDetail(accountName))

                    override fun openAddAccount() = backStack.add(Route.AddAccount)

                    override fun openSettings() = backStack.add(Route.Settings)
                }
            }
        AccountsScreen(
            state =
                AccountsUiState(
                    hasLoaded = hasLoaded,
                    selectedAccountName = selectedAccountName,
                    accounts =
                        accounts.map { account ->
                            AccountRow(
                                accountName = account.accountName,
                                providerId = account.providerId,
                                syncing = account.accountName in syncing,
                                lastSyncError = viewModel.formatSyncError(account.lastSyncError),
                                lastSyncedAt =
                                    account.lastSyncEpochMs
                                        .takeIf { it > 0 }
                                        ?.let { formatTime(context, it) },
                            )
                        },
                ),
            actions = actions,
        )
    }
}

/**
 * The accounts list, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    state: AccountsUiState,
    actions: AccountsActions,
) {
    val twoPane = isMediumWidth()
    val addAccountDesc = stringResource(R.string.add_account_title)
    AppScaffold(
        isRefreshing = !state.hasLoaded,
        title = stringResource(R.string.accounts_title),
        actions = {
            IconButton(onClick = { actions.openSettings() }) {
                IconSettings()
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { actions.openAddAccount() },
                modifier = Modifier.semantics { contentDescription = addAccountDesc },
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconAdd()
                }
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            if (!state.hasLoaded && state.accounts.isEmpty()) {
                Box(Modifier.fillMaxSize())
            } else if (state.accounts.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.no_accounts),
                    icon = { IconProvider() },
                    action = {
                        Button(onClick = { actions.openAddAccount() }) {
                            Text(stringResource(R.string.add_account_title))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 88.dp),
                ) {
                    items(state.accounts, key = { it.accountName }) { account ->
                        AccountListRow(
                            account = account,
                            isSelected = twoPane && account.accountName == state.selectedAccountName,
                            onOpen = { actions.openAccount(account.accountName) },
                            onSyncNow = { actions.syncNow(account.accountName) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountListRow(
    account: AccountRow,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val provider = ProviderRegistry.get(account.providerId)
    val syncAccountDesc = stringResource(R.string.sync_account_description, account.accountName)
    val isLiveStatus = account.syncing || account.lastSyncError != null
    val colors =
        if (isSelected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors()
        }
    ListItem(
        modifier =
            Modifier
                .clickable(onClick = onOpen)
                .semantics { if (isSelected) selected = true },
        colors = colors,
        content = {
            Text(
                account.accountName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("everysync-title-${account.accountName}"),
            )
        },
        supportingContent = {
            Column {
                Text(
                    provider?.displayName ?: account.providerId,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        account.syncing -> stringResource(R.string.syncing)
                        account.lastSyncError != null -> account.lastSyncError
                        account.lastSyncedAt != null ->
                            stringResource(R.string.last_synced, account.lastSyncedAt)
                        else -> stringResource(R.string.never_synced)
                    },
                    color =
                        if (!account.syncing && account.lastSyncError != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        if (isLiveStatus) {
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        } else {
                            Modifier
                        },
                )
            }
        },
        leadingContent = {
            Box(Modifier.clearAndSetSemantics {}) {
                (provider?.icon ?: { IconProvider() })()
            }
        },
        trailingContent = {
            IconButton(
                onClick = onSyncNow,
                enabled = !account.syncing,
                modifier = Modifier.semantics { contentDescription = syncAccountDesc },
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconRefresh()
                }
            }
        },
    )
}

private fun formatTime(
    context: Context,
    millis: Long,
): String = DateString.dateTime(Instant.fromEpochMilliseconds(millis), is24Hour(context))
