package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.everysync.data.Settings
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.ui.dialogs.RestoreSnapshotDialog
import com.vayunmathur.everysync.platform.AccountDetailActions
import com.vayunmathur.everysync.platform.AccountDetailUiState
import com.vayunmathur.everysync.platform.AccountRow
import com.vayunmathur.everysync.platform.AccountsActions
import com.vayunmathur.everysync.platform.AccountsUiState
import com.vayunmathur.everysync.platform.AddAccountActions
import com.vayunmathur.everysync.platform.SettingsActions
import com.vayunmathur.everysync.platform.SettingsUiState
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ShareVaultDialog
import com.vayunmathur.library.ui.VaultJoinRequest
import com.vayunmathur.library.ui.VaultMember

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/**
 * Store listing images for `:everysync`. See `common-conventions-preview-metadata`.
 *
 * The four screens tell the whole story: what is syncing, everything you can sync from,
 * what each account is allowed to touch, and how often it runs.
 *
 * Everything here is a literal — no account store, no AccountManager, no network — which
 * is also what makes the images reproducible from a clean checkout. In particular the
 * "last synced" stamps are fixed strings rather than a formatted `System.currentTimeMillis()`,
 * so re-running `:everysync:metadata` tomorrow produces the same PNGs.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…).
 */
class MetadataPreviews {

    @PreviewTest
    @Preview(name = "1-accounts", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Accounts() {
        DynamicTheme(darkTheme = true) {
            AccountsScreen(
                state = AccountsUiState(
                    accounts = listOf(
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

    @PreviewTest
    @Preview(name = "2-add-account", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2AddAccount() {
        DynamicTheme(darkTheme = true) {
            AddAccountScreen(actions = AddAccountActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "3-account-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Account() {
        DynamicTheme(darkTheme = true) {
            AccountDetailScreen(
                state = AccountDetailUiState(
                    accountName = "Personal vaults",
                    providerId = "e2ee",
                    enabledTypes = setOf(DataType.CONTACTS, DataType.CALENDAR),
                ),
                actions = AccountDetailActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Settings() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state = SettingsUiState(
                    intervalMinutes = 60L,
                    wifiOnly = true,
                    conflictPolicy = Settings.CONFLICT_LWW,
                ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview5Expanded() {
        DynamicTheme(darkTheme = true) {
            // Expanded windows keep the accounts list visible while the selected
            // account's detail opens beside it instead of covering it.
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    AccountsScreen(
                        state = AccountsUiState(
                            accounts = listOf(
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
                Box(Modifier.weight(0.6f).fillMaxHeight()) {
                    AccountDetailScreen(
                        state = AccountDetailUiState(
                            accountName = "Personal vaults",
                            providerId = "e2ee",
                            enabledTypes = setOf(DataType.CONTACTS, DataType.CALENDAR),
                        ),
                        actions = AccountDetailActions.Noop,
                    )
                }
            }
        }
    }
    @PreviewTest
    @Preview(name = "6-share-vault", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6ShareVault() {
        DynamicTheme(darkTheme = true) {
            // The shared vault dialog with sample data: title, link, members,
            // one pending request and a computed safety code. All literals so
            // re-running `:everysync:metadata` produces the same PNG.
            ShareVaultDialog(
                vaultTitle = "Family contacts",
                shareLink = "https://maproj.org/es/share#id=abc&owner=device-1&type=contacts",
                deviceId = "device-1",
                roles = listOf("owner", "editor", "viewer"),
                members = listOf(
                    VaultMember(id = "device-1", name = "", role = "owner"),
                    VaultMember(id = "device-2", name = "Sam", role = "editor"),
                ),
                pendingRequests = listOf(VaultJoinRequest(requesterId = "device-3", name = "Alex")),
                isOwner = true,
                safetyCode = "12345 67890",
                computingCode = false,
                onShareLink = {},
                onSendInvite = { _, _ -> },
                onApproveRequest = {},
                onDenyRequest = {},
                onComputeSafetyCode = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-restore-snapshot-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7RestoreSnapshotDialog() {
        DynamicTheme(darkTheme = true) {
            RestoreSnapshotDialog(
                dayEpochMs = 1_741_651_200_000L,
                dataType = "notes",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8Loading() {
        DynamicTheme(darkTheme = true) {
            EverysyncLoadingScreen(
                onOpenSettings = {},
                onAddAccount = {},
            )
        }
    }
}
