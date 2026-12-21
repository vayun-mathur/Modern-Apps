package com.vayunmathur.passwords.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.BackupButtons
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.SettingsDivider
import com.vayunmathur.library.ui.SettingsFooter
import com.vayunmathur.library.ui.SettingsMenuRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.domain.ImportSource
import com.vayunmathur.passwords.platform.PasswordsViewModel

private const val SETTINGS_TAG = "PasswordsSettings"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(
    backStack: com.vayunmathur.library.util.NavBackStack<com.vayunmathur.passwords.Route>,
    passwordsViewModel: PasswordsViewModel,
) {
    val importing by passwordsViewModel.importing.collectAsState()
    val message by passwordsViewModel.importMessage.collectAsState()
    val messenger = rememberMessenger()
    val filePickerUnavailable = stringResource(R.string.file_picker_unavailable)

    // Survives process death while the system document picker is in the foreground.
    var selectedSource by rememberSaveable { mutableStateOf<ImportSource?>(null) }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            selectedSource?.let { source ->
                passwordsViewModel.importCsv(uri, source)
            }
        }
        selectedSource = null
    }

    SettingsPage(
        backStack = backStack,
        importing = importing,
        importMessage = message,
        onSelectImportSource = { source ->
            selectedSource = source
            try {
                pickLauncher.launch(
                    arrayOf(
                        "text/csv",
                        "text/plain",
                        "application/octet-stream",
                        "text/comma-separated-values",
                    ),
                )
            } catch (expected: ActivityNotFoundException) {
                selectedSource = null
                Log.error(SETTINGS_TAG, "No file picker available for CSV import", expected)
                messenger.show(filePickerUnavailable)
            }
        },
        actions = {
            BackupButtons(
                format = passwordsViewModel.buildBackupFormat(),
            )
        },
        syncContent = {
            KdbxSyncSection(
                onOpenVaultPassword = {
                    backStack.add(com.vayunmathur.passwords.Route.VaultPasswordDialog)
                },
                onOpenResolveQuarantine = { reason ->
                    backStack.add(
                        com.vayunmathur.passwords.Route.ResolveQuarantineDialog(reason),
                    )
                },
                onNewDocumentCreated = passwordsViewModel::onCreateKdbxFile,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(
    backStack: com.vayunmathur.library.util.NavBackStack<com.vayunmathur.passwords.Route>,
    importing: Boolean,
    importMessage: String?,
    onSelectImportSource: (ImportSource) -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    syncContent: @Composable () -> Unit,
) {
    DetailScaffold(
        title = stringResource(R.string.settings),
        backStack = backStack,
        isRefreshing = importing,
        refreshEnabled = false,
        actions = actions,
    ) {
        SettingsSection {
            val sourceLabels = ImportSource.entries.associateWith { stringResource(it.label) }
            SettingsMenuRow(
                title = stringResource(R.string.import_passwords),
                items = ImportSource.entries,
                itemLabel = { sourceLabels.getValue(it) },
                onItemClick = onSelectImportSource,
                supportingText = stringResource(R.string.import_csv_warning),
                enabled = !importing,
            )
            if (importing) {
                SettingsFooter(
                    text = stringResource(R.string.importing),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            importMessage?.let {
                SettingsFooter(
                    text = it,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        SettingsDivider()
        syncContent()
    }
}
