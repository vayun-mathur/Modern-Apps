package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.everysync.R
import com.vayunmathur.everysync.data.Settings
import com.vayunmathur.everysync.data.VaultMeta
import com.vayunmathur.everysync.platform.AccountDetailActions
import com.vayunmathur.everysync.platform.AccountDetailUiState
import com.vayunmathur.everysync.platform.AccountRow
import com.vayunmathur.everysync.platform.AccountsActions
import com.vayunmathur.everysync.platform.AccountsUiState
import com.vayunmathur.everysync.platform.SettingsActions
import com.vayunmathur.everysync.platform.SettingsUiState
import com.vayunmathur.everysync.platform.VaultUiState
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.provider.E2eeProvider
import com.vayunmathur.everysync.sync.SnapshotStore.SnapshotMeta
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val SAMPLE_DAY_MS = 1_741_651_200_000L
private const val SAMPLE_PREV_DAY_MS = 1_741_564_800_000L
private const val SAMPLE_DEVICE_ID = "device-1"

/**
 * Translator-only screenshot previews (`group = "translate"`) covering non-store UI states:
 * empty states, permissions wall, sync error banners, all vault data types, snapshot states,
 * and transient snackbars. Kept out of store listings (`phone/` / `large-tablet/`) while
 * providing exact red-box bounding rects in `metadata_data/photos/everysync/strings.json`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-accounts-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90AccountsEmpty() {
        DynamicTheme(darkTheme = true) {
            AccountsScreen(
                state = AccountsUiState(accounts = emptyList(), hasLoaded = true),
                actions = AccountsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-accounts-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91AccountsStates() {
        DynamicTheme(darkTheme = true) {
            AccountsScreen(
                state =
                    AccountsUiState(
                        accounts =
                            listOf(
                                AccountRow(
                                    accountName = "Work sync",
                                    providerId = "e2ee",
                                    syncing = true,
                                ),
                                AccountRow(
                                    accountName = "New account",
                                    providerId = "e2ee",
                                    lastSyncedAt = null,
                                ),
                                AccountRow(
                                    accountName = "Home contacts",
                                    providerId = "e2ee",
                                    lastSyncError = stringResource(R.string.sync_error_pull_failed),
                                ),
                                AccountRow(
                                    accountName = "Shared notes",
                                    providerId = "e2ee",
                                    lastSyncError = stringResource(R.string.sync_error_undecryptable),
                                ),
                                AccountRow(
                                    accountName = "Local passwords",
                                    providerId = "e2ee",
                                    lastSyncError = stringResource(R.string.sync_error_local_read),
                                ),
                                AccountRow(
                                    accountName = "Backup relay",
                                    providerId = "e2ee",
                                    lastSyncError = stringResource(R.string.sync_error_relay_unavailable),
                                ),
                            ),
                    ),
                actions = AccountsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-account-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92AccountPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                AccountDetailPlaceholder()
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-account-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93AccountNotFound() {
        DynamicTheme(darkTheme = true) {
            AccountDetailScreen(
                state =
                    AccountDetailUiState(
                        accountName = "Removed account",
                        providerId = null,
                    ),
                actions = AccountDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-settings-invalid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SettingsInvalid() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        intervalMinutes = 5L,
                        wifiOnly = false,
                        conflictPolicy = Settings.CONFLICT_REMOTE,
                    ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-need-permissions", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95NeedPermissions() {
        DynamicTheme(darkTheme = true) {
            val needPerms = stringResource(R.string.need_permissions)
            AppScaffold(title = stringResource(R.string.accounts_title)) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    PermissionWall(
                        title = needPerms,
                        actionLabel = needPerms,
                        onRequest = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-sync-error-banner", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SyncErrorBanner() {
        DynamicTheme(darkTheme = true) {
            AccountDetailScreen(
                state =
                    AccountDetailUiState(
                        accountName = "Personal vaults",
                        providerId = "e2ee",
                        enabledTypes = setOf(DataType.CONTACTS, DataType.CALENDAR),
                        syncErrorText = stringResource(R.string.sync_error_pull_failed),
                    ),
                actions = AccountDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-vaults-all-types", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97VaultsAllTypes() {
        DynamicTheme(darkTheme = true) {
            DetailScaffold(
                title = "Personal vaults",
                onNavigateBack = {},
            ) {
                VaultSharingSection(
                    vaults =
                        listOf(
                            sampleVault("v-contacts", E2eeProvider.CH_CONTACTS, "Family contacts"),
                            sampleVault("v-calendar", E2eeProvider.CH_CALENDAR, "Shared calendar"),
                            sampleVault("v-passwords", E2eeProvider.CH_PASSWORDS, "Household logins"),
                            sampleVault("v-notes", E2eeProvider.CH_NOTES, "Trip notes"),
                            sampleVault("v-todos", E2eeProvider.CH_TODOS, "Errands"),
                        ),
                    deviceId = SAMPLE_DEVICE_ID,
                    safetyCode = null,
                    computingCode = false,
                    actions = AccountDetailActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-snapshots", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98Snapshots() {
        DynamicTheme(darkTheme = true) {
            DetailScaffold(
                title = "Personal vaults",
                onNavigateBack = {},
            ) {
                SnapshotSection(
                    snapshots =
                        listOf(
                            SnapshotMeta(
                                vaultId = "v-notes",
                                dataType = E2eeProvider.CH_NOTES,
                                dayEpochMs = SAMPLE_DAY_MS,
                                recordCount = 1,
                            ),
                            SnapshotMeta(
                                vaultId = "v-contacts",
                                dataType = E2eeProvider.CH_CONTACTS,
                                dayEpochMs = SAMPLE_PREV_DAY_MS,
                                recordCount = 42,
                            ),
                        ),
                    restoring = true,
                    onRestoreRequest = {},
                    onSnapshotNow = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-vault-invite-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aVaultInviteSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlay(
                messages =
                    listOf(
                        stringResource(R.string.invite_sent),
                        stringResource(R.string.invite_failed),
                        stringResource(R.string.approve_request_failed),
                        stringResource(R.string.deny_request_failed),
                        stringResource(R.string.vault_refresh_failed),
                    ),
            ) {
                AccountDetailScreen(
                    state =
                        AccountDetailUiState(
                            accountName = "Personal vaults",
                            providerId = "e2ee",
                            enabledTypes = setOf(DataType.CONTACTS, DataType.CALENDAR),
                        ),
                    actions = AccountDetailActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-vault-action-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bVaultActionSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlay(
                messages =
                    listOf(
                        stringResource(R.string.vault_created),
                        stringResource(R.string.vault_create_failed),
                        stringResource(R.string.safety_code_failed),
                        stringResource(R.string.join_request_received),
                    ),
            ) {
                AccountDetailScreen(
                    state =
                        AccountDetailUiState(
                            accountName = "Personal vaults",
                            providerId = "e2ee",
                            enabledTypes = setOf(DataType.CONTACTS, DataType.CALENDAR),
                        ),
                    actions = AccountDetailActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-join-link-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cJoinLinkSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlay(
                messages =
                    listOf(
                        stringResource(R.string.join_request_sending),
                        stringResource(R.string.join_request_sent),
                        stringResource(R.string.join_request_failed),
                    ),
            ) {
                AccountsScreen(
                    state =
                        AccountsUiState(
                            accounts =
                                listOf(
                                    AccountRow(
                                        accountName = "Personal vaults",
                                        providerId = "e2ee",
                                        lastSyncedAt = "3/12/25 9:41 AM",
                                    ),
                                ),
                        ),
                    actions = AccountsActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99d-snapshot-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dSnapshotSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlay(
                messages =
                    listOf(
                        stringResource(R.string.snapshot_take_failed),
                        pluralStringResource(R.plurals.snapshot_restored, 1, 1),
                        pluralStringResource(R.plurals.snapshot_restored, 12, 12),
                        stringResource(R.string.snapshot_restore_failed),
                    ),
            ) {
                DetailScaffold(
                    title = "Personal vaults",
                    onNavigateBack = {},
                ) {
                    SnapshotSection(
                        snapshots = emptyList(),
                        restoring = false,
                        onRestoreRequest = {},
                        onSnapshotNow = {},
                    )
                }
            }
        }
    }
}

private fun sampleVault(
    id: String,
    dataType: String,
    title: String,
): VaultUiState =
    VaultUiState(
        meta =
            VaultMeta(
                vaultId = id,
                dataType = dataType,
                title = title,
                keyB64 = "",
                ownerDeviceId = SAMPLE_DEVICE_ID,
            ),
    )

@Composable
private fun SnackbarOverlay(
    messages: List<String>,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        content()
        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            messages.forEach { message ->
                Snackbar {
                    Text(message)
                }
            }
        }
    }
}
