package com.vayunmathur.passwords.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.Route
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.domain.ImportSource
import com.vayunmathur.passwords.platform.KdbxSyncUiState
import com.vayunmathur.passwords.platform.MenuUiState
import com.vayunmathur.passwords.platform.PasswordEditUiState
import com.vayunmathur.passwords.platform.PasswordUiState
import com.vayunmathur.passwords.platform.PasswordsActions
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import com.vayunmathur.passwords.ui.dialogs.PasskeyLinkDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val NOW = 1_700_000_000_000L
private const val FIXED_TIMESTAMP = "Nov 14, 2023 10:13 AM"

private val TranslateMail = Password(
    id = 1,
    name = "Example Mail",
    email = "sample.user@example.com",
    password = "sample-passphrase",
    totpSecret = "JBSWY3DPEHPK3PXP",
    websites = listOf("mail.example.com"),
    syncId = "00000000000000000000000000000001",
)

private val TranslateBank = Password(
    id = 2,
    name = "Sample Bank",
    username = "sampleuser",
    email = "sample.user@example.com",
    password = "another-sample-value",
    totpSecret = "KRSXG5CTMVRXEZLU",
    note = "Recovery codes: 1234-5678",
    websites = listOf("bank.example.com"),
)

private val TranslateMinimalPassword = Password(
    id = 9,
    name = "",
    username = "",
    email = "",
    password = "sample-passphrase",
    totpSecret = null,
    websites = emptyList(),
)

private val TranslatePasskey = Passkey(
    id = 1,
    rpId = "example.com",
    rpName = "Example",
    credentialId = "c2FtcGxlLWNyZWRlbnRpYWw",
    userId = "sample-user",
    userName = "sample.user@example.com",
    userDisplayName = "Sample User",
    linkedPasswordSyncId = TranslateMail.syncId,
)

private val TranslatePasskeyNoRpName = Passkey(
    id = 2,
    rpId = "example.org",
    rpName = "",
    credentialId = "c2FtcGxlLWNyZWRlbnRpYWwy",
    userId = "sample-user-2",
    userName = "demo@example.org",
    userDisplayName = "Demo User",
)

@Composable
private fun ScreenWithSnackbar(
    snackbarMessage: String,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        content()
        Snackbar(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp),
        ) {
            Text(snackbarMessage)
        }
    }
}

@Composable
private fun MenuSurfaceOverlay(
    topPaddingDp: Int,
    items: List<String>,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .padding(top = topPaddingDp.dp, start = 24.dp)
            .width(240.dp),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            for (label in items) {
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {},
                )
            }
        }
    }
}

@Composable
private fun PreviewSettingsHost(
    syncState: KdbxSyncUiState,
    importing: Boolean = false,
) {
    SettingsPage(
        backStack = rememberNavBackStack<Route>(Route.Settings),
        importing = importing,
        importMessage = null,
        onSelectImportSource = {},
        syncContent = {
            KdbxSyncSection(state = syncState)
        },
    )
}

/**
 * Non-store translation-context previews for `:passwords`.
 * Rendered under `group = "translate"` so every translatable UI string gets an exact
 * red-box capture in `metadata_data/photos/passwords/strings.json` without affecting
 * F-Droid store screenshots.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-add-password-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90AddPasswordEmpty() {
        DynamicTheme(darkTheme = true) {
            PasswordEditScreen(
                state = PasswordEditUiState(saved = Password(), draft = Password()),
                actions = PasswordsActions.Noop,
                initialShowPassword = true,
                initialSaveError = stringResource(R.string.name_required),
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-edit-website-invalid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91EditWebsiteInvalid() {
        DynamicTheme(darkTheme = true) {
            PasswordEditScreen(
                state = PasswordEditUiState(saved = TranslateBank, draft = TranslateBank),
                actions = PasswordsActions.Noop,
                initialSaveError = stringResource(R.string.website_invalid),
                initialWebsiteInput = "bad website",
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-password-minimal-revealed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92PasswordMinimalRevealed() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(snackbarMessage = stringResource(R.string.totp_copied)) {
                PasswordScreen(
                    state = PasswordUiState(
                        password = TranslateMinimalPassword,
                        passkeys = emptyList(),
                        now = { NOW },
                    ),
                    actions = PasswordsActions.Noop,
                    initialShowPassword = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-passkey-detached", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93PasskeyDetached() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(snackbarMessage = stringResource(R.string.passkey_unlinked_message)) {
                PasskeyScreen(
                    backStack = rememberNavBackStack<Route>(Route.Menu),
                    passkey = TranslatePasskeyNoRpName,
                    linkedName = null,
                    isDetached = true,
                    isManual = false,
                    createdText = FIXED_TIMESTAMP,
                    lastUsedText = FIXED_TIMESTAMP,
                    onDelete = {},
                    onPickLink = {},
                    onUnlink = {},
                    onUseAuto = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-passkey-unlinked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PasskeyUnlinked() {
        DynamicTheme(darkTheme = true) {
            PasskeyScreen(
                backStack = rememberNavBackStack<Route>(Route.Menu),
                passkey = TranslatePasskey,
                linkedName = null,
                isDetached = false,
                isManual = false,
                createdText = FIXED_TIMESTAMP,
                lastUsedText = FIXED_TIMESTAMP,
                onDelete = {},
                onPickLink = {},
                onUnlink = {},
                onUseAuto = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-passkey-auto-linked", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PasskeyAutoLinked() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(
                snackbarMessage = stringResource(R.string.passkey_linked_message, TranslateMail.name),
            ) {
                PasskeyScreen(
                    backStack = rememberNavBackStack<Route>(Route.Menu),
                    passkey = TranslatePasskey,
                    linkedName = TranslateMail.name,
                    isDetached = false,
                    isManual = false,
                    createdText = FIXED_TIMESTAMP,
                    lastUsedText = FIXED_TIMESTAMP,
                    onDelete = {},
                    onPickLink = {},
                    onUnlink = {},
                    onUseAuto = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-passkey-link-dialog-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PasskeyLinkDialogEmpty() {
        DynamicTheme(darkTheme = true) {
            PasskeyLinkDialog(
                passwords = emptyList(),
                onDismiss = {},
                onSelect = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-vault-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97VaultDetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                VaultDetailPlaceholder()
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-settings-default", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SettingsDefault() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(snackbarMessage = stringResource(R.string.file_picker_unavailable)) {
                PreviewSettingsHost(
                    importing = true,
                    syncState = KdbxSyncUiState(
                        enabled = false,
                        documentUri = "",
                        lastSyncText = null,
                        passwordSaved = false,
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-settings-import-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SettingsImportMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                PreviewSettingsHost(
                    syncState = KdbxSyncUiState(
                        enabled = true,
                        documentUri = "content://docs/passwords.kdbx",
                        lastSyncText = FIXED_TIMESTAMP,
                        passwordSaved = true,
                    ),
                )
                MenuSurfaceOverlay(
                    topPaddingDp = 136,
                    items = ImportSource.entries.map { stringResource(it.label) },
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "991-settings-kdbx-file-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview991SettingsKdbxFileMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                PreviewSettingsHost(
                    syncState = KdbxSyncUiState(
                        enabled = true,
                        documentUri = "content://docs/passwords.kdbx",
                        lastSyncText = FIXED_TIMESTAMP,
                        passwordSaved = true,
                    ),
                )
                MenuSurfaceOverlay(
                    topPaddingDp = 340,
                    items = listOf(
                        stringResource(R.string.sync_choose_file),
                        stringResource(R.string.sync_create_file),
                    ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "992-settings-sync-quarantined", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview992SettingsSyncQuarantined() {
        DynamicTheme(darkTheme = true) {
            PreviewSettingsHost(
                syncState = KdbxSyncUiState(
                    enabled = true,
                    documentUri = "content://docs/passwords.kdbx",
                    lastSyncText = FIXED_TIMESTAMP,
                    status = KdbxSyncSettings.STATUS_QUARANTINED,
                    quarantine = KdbxSyncSettings.QUARANTINE_FOREIGN_DELETE,
                    quarantineAtText = FIXED_TIMESTAMP,
                    passwordSaved = true,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "993-settings-sync-error-file-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview993SettingsSyncErrorFileMissing() {
        DynamicTheme(darkTheme = true) {
            PreviewSettingsHost(
                syncState = KdbxSyncUiState(
                    enabled = true,
                    documentUri = "content://docs/passwords.kdbx",
                    lastSyncText = FIXED_TIMESTAMP,
                    status = KdbxSyncSettings.STATUS_ERROR,
                    error = "file_missing",
                    passwordSaved = true,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "994-settings-sync-error-wrong-password", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview994SettingsSyncErrorWrongPassword() {
        DynamicTheme(darkTheme = true) {
            PreviewSettingsHost(
                syncState = KdbxSyncUiState(
                    enabled = true,
                    documentUri = "content://docs/passwords.kdbx",
                    lastSyncText = FIXED_TIMESTAMP,
                    status = KdbxSyncSettings.STATUS_ERROR,
                    error = "wrong_password",
                    passwordSaved = true,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "995-settings-sync-error-verify-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview995SettingsSyncErrorVerifyFailed() {
        DynamicTheme(darkTheme = true) {
            PreviewSettingsHost(
                syncState = KdbxSyncUiState(
                    enabled = true,
                    documentUri = "content://docs/passwords.kdbx",
                    lastSyncText = FIXED_TIMESTAMP,
                    status = KdbxSyncSettings.STATUS_ERROR,
                    error = "verify_failed",
                    passwordSaved = true,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "996-settings-sync-error-generic", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview996SettingsSyncErrorGeneric() {
        DynamicTheme(darkTheme = true) {
            PreviewSettingsHost(
                syncState = KdbxSyncUiState(
                    enabled = true,
                    documentUri = "content://docs/passwords.kdbx",
                    lastSyncText = FIXED_TIMESTAMP,
                    status = KdbxSyncSettings.STATUS_ERROR,
                    error = "No space left on device",
                    passwordSaved = true,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "997-cable-bluetooth-disabled", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview997CableBluetoothDisabled() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(snackbarMessage = stringResource(R.string.cable_bluetooth_disabled_message)) {
                MenuScreen(
                    backStack = rememberNavBackStack<Route>(Route.Menu),
                    state = MenuUiState(
                        passwords = listOf(TranslateMail, TranslateBank),
                        passkeys = listOf(TranslatePasskey),
                        now = { NOW },
                    ),
                    actions = PasswordsActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "998-cable-bluetooth-unsupported", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview998CableBluetoothUnsupported() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(snackbarMessage = stringResource(R.string.cable_bluetooth_unsupported_message)) {
                MenuScreen(
                    backStack = rememberNavBackStack<Route>(Route.Menu),
                    state = MenuUiState(
                        passwords = listOf(TranslateMail, TranslateBank),
                        passkeys = listOf(TranslatePasskey),
                        now = { NOW },
                    ),
                    actions = PasswordsActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "999-cable-request-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview999CableRequestFailed() {
        DynamicTheme(darkTheme = true) {
            ScreenWithSnackbar(snackbarMessage = stringResource(R.string.cable_status_failed)) {
                MenuScreen(
                    backStack = rememberNavBackStack<Route>(Route.Menu),
                    state = MenuUiState(
                        passwords = listOf(TranslateMail, TranslateBank),
                        passkeys = listOf(TranslatePasskey),
                        now = { NOW },
                    ),
                    actions = PasswordsActions.Noop,
                )
            }
        }
    }
}
