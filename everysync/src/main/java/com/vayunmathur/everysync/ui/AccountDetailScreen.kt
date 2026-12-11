package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.everysync.R
import com.vayunmathur.everysync.Route
import com.vayunmathur.everysync.platform.AccountDetailActions
import com.vayunmathur.everysync.platform.AccountDetailUiState
import com.vayunmathur.everysync.platform.EverySyncViewModel
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.provider.ProviderRegistry
import com.vayunmathur.everysync.provider.SyncProvider
import com.vayunmathur.everysync.sync.SnapshotStore.SnapshotMeta
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ButtonDefaults
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText

private val EXPANDED_TWO_COLUMN_MIN_WIDTH = 840.dp
private val EXPANDED_DETAIL_MAX_WIDTH = 1040.dp

/** Binds [EverySyncViewModel] and the back stack to the stateless [AccountDetailScreen]. */
@Composable
fun AccountDetailScreen(
    backStack: NavBackStack<Route>,
    viewModel: EverySyncViewModel,
    accountName: String,
) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val config = accounts.firstOrNull { it.accountName == accountName }
    val vaults by viewModel.vaults.vaults.collectAsStateWithLifecycle()
    val deviceId by viewModel.vaults.deviceId.collectAsStateWithLifecycle()
    val vaultUi by viewModel.vaults.vaultUi.collectAsStateWithLifecycle()
    val safetyCode by viewModel.safetyCode.collectAsStateWithLifecycle()
    val computingCode by viewModel.computingCode.collectAsStateWithLifecycle()
    val snapshots by viewModel.snapshots.collectAsStateWithLifecycle()
    val restoring by viewModel.restoring.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        viewModel.vaults.load()
        viewModel.loadSnapshots()
    }
    val actions =
        remember(viewModel, backStack) {
            object : AccountDetailActions {
                override fun toggleType(
                    accountName: String,
                    type: DataType,
                    enabled: Boolean,
                ) = viewModel.toggleType(accountName, type, enabled)

                override fun syncNow(accountName: String) = viewModel.syncNow(accountName)

                override fun restoreSnapshot(snapshot: SnapshotMeta) = viewModel.restoreSnapshot(snapshot)

                override fun openRestoreSnapshot(snapshot: SnapshotMeta) {
                    backStack.add(
                        Route.RestoreSnapshotDialog(
                            vaultId = snapshot.vaultId,
                            dataType = snapshot.dataType,
                            dayEpochMs = snapshot.dayEpochMs,
                            recordCount = snapshot.recordCount,
                            blobCount = snapshot.blobCount,
                            takenAtMs = snapshot.takenAtMs,
                        ),
                    )
                }

                override fun snapshotNow() = viewModel.snapshotNow()

                override fun removeAccount(accountName: String) {
                    viewModel.removeAccount(accountName)
                    backStack.pop()
                }

                override fun back() = backStack.pop()

                override fun createVault(
                    dataType: String,
                    title: String,
                ) {
                    viewModel.vaults.createVault(dataType, title) { ok ->
                        viewModel.announce(if (ok) R.string.vault_created else R.string.vault_create_failed)
                    }
                }

                override fun refreshVaults() {
                    viewModel.vaults.refreshInbox()
                }

                override fun sendInvite(
                    vaultId: String,
                    recipientId: String,
                    role: String,
                    onResult: (Boolean) -> Unit,
                ) = viewModel.vaults.sendInvite(vaultId, recipientId, role, onResult)

                override fun approveRequest(
                    vaultId: String,
                    requesterId: String,
                ) = viewModel.vaults.approveRequest(vaultId, requesterId)

                override fun denyRequest(
                    vaultId: String,
                    requesterId: String,
                ) = viewModel.vaults.denyRequest(vaultId, requesterId)

                override fun computeSafetyCode(recipientId: String) = viewModel.computeSafetyCode(recipientId)

                override fun clearSafetyCode() = viewModel.clearSafetyCode()

                override fun offerableRoles(dataType: String) = viewModel.offerableRoles(dataType)
            }
        }

    AccountDetailScreen(
        state =
            AccountDetailUiState(
                accountName = accountName,
                providerId = config?.providerId,
                enabledTypes = config?.enabledTypes.orEmpty(),
                vaults = vaults.mapNotNull { vaultUi[it.vaultId] },
                deviceId = deviceId,
                safetyCode = safetyCode,
                computingCode = computingCode,
                syncErrorText = config?.lastSyncError?.let { viewModel.formatSyncError(it) },
                snapshots =
                    snapshots.filter { snap ->
                        vaults.any { it.vaultId == snap.vaultId }
                    },
                restoring = restoring,
            ),
        actions = actions,
    )
}

/**
 * The per-account screen, with no dependency on the ViewModel or the back stack so it can
 * be rendered from a `@Preview` — see `src/screenshotTest`, which is where the store
 * listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailScreen(
    state: AccountDetailUiState,
    actions: AccountDetailActions,
) {
    val provider = state.providerId?.let { ProviderRegistry.get(it) }
    val expandedWindow = isExpandedWidth()

    DetailScaffold(
        title = {
            Text(
                state.accountName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("everysync-title-${state.accountName}"),
            )
        },
        onNavigateBack = { actions.back() },
        fullBleed = expandedWindow,
    ) {
        if (provider == null) {
            Text(
                stringResource(R.string.account_not_found),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                    Modifier
                        .widthIn(max = DesktopContentMaxWidth)
                        .fillMaxWidth()
                        .align(Alignment.CenterHorizontally),
            )
            return@DetailScaffold
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (maxWidth >= EXPANDED_TWO_COLUMN_MIN_WIDTH) {
                Row(
                    modifier =
                        Modifier
                            .widthIn(max = EXPANDED_DETAIL_MAX_WIDTH)
                            .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        AccountControlsBlock(state, provider, actions)
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        AccountVaultsAndSnapshotsBlock(state, actions)
                    }
                }
            } else {
                Column(
                    modifier =
                        Modifier
                            .widthIn(max = DesktopContentMaxWidth)
                            .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    AccountControlsBlock(state, provider, actions)
                    HorizontalDivider()
                    AccountVaultsAndSnapshotsBlock(state, actions)
                }
            }
        }
    }
}

@Composable
private fun AccountControlsBlock(
    state: AccountDetailUiState,
    provider: SyncProvider,
    actions: AccountDetailActions,
) {
    state.syncErrorText?.let { errorText ->
        SyncErrorBanner(errorText = errorText)
    }
    DetailSection(
        title = stringResource(R.string.sync_types_title),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (DataType.CONTACTS in provider.capabilities) {
            TypeToggle(R.string.sync_contacts, DataType.CONTACTS in state.enabledTypes) {
                actions.toggleType(state.accountName, DataType.CONTACTS, it)
            }
        }
        if (DataType.CALENDAR in provider.capabilities) {
            TypeToggle(R.string.sync_calendar, DataType.CALENDAR in state.enabledTypes) {
                actions.toggleType(state.accountName, DataType.CALENDAR, it)
            }
        }
        if (DataType.PASSWORDS in provider.capabilities) {
            TypeToggle(R.string.sync_passwords, DataType.PASSWORDS in state.enabledTypes) {
                actions.toggleType(state.accountName, DataType.PASSWORDS, it)
            }
        }
        if (DataType.NOTES in provider.capabilities) {
            TypeToggle(R.string.sync_notes, DataType.NOTES in state.enabledTypes) {
                actions.toggleType(state.accountName, DataType.NOTES, it)
            }
        }
        if (DataType.TODOS in provider.capabilities) {
            TypeToggle(R.string.sync_todos, DataType.TODOS in state.enabledTypes) {
                actions.toggleType(state.accountName, DataType.TODOS, it)
            }
        }
    }

    Button(
        onClick = { actions.syncNow(state.accountName) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(
            stringResource(R.string.sync_now),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    HorizontalDivider()
    OutlinedButton(
        onClick = { actions.removeAccount(state.accountName) },
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(
            stringResource(R.string.remove_account),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AccountVaultsAndSnapshotsBlock(
    state: AccountDetailUiState,
    actions: AccountDetailActions,
) {
    VaultSharingSection(
        vaults = state.vaults,
        deviceId = state.deviceId,
        safetyCode = state.safetyCode,
        computingCode = state.computingCode,
        actions = actions,
        modifier = Modifier.fillMaxWidth(),
    )

    if (state.snapshots.isNotEmpty() || state.vaults.isNotEmpty()) {
        HorizontalDivider()
        SnapshotSection(
            snapshots = state.snapshots,
            restoring = state.restoring,
            onRestoreRequest = { actions.openRestoreSnapshot(it) },
            onSnapshotNow = { actions.snapshotNow() },
        )
    }
}

@Composable
private fun TypeToggle(
    labelRes: Int,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SettingsSwitchRow(
        title = stringResource(labelRes),
        checked = checked,
        onCheckedChange = onChange,
    )
}
