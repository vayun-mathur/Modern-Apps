package com.vayunmathur.passwords.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.SettingsDivider
import com.vayunmathur.library.ui.SettingsFooter
import com.vayunmathur.library.ui.SettingsMenuRow
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.platform.KdbxSyncUiState
import com.vayunmathur.passwords.sync.KdbxPasswordHelper
import com.vayunmathur.passwords.sync.KdbxSyncScheduler
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import kotlinx.coroutines.launch
import java.util.Date

private const val KDBX_SYNC_SECTION_TAG = "KdbxSyncSection"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KdbxSyncSection(
    onOpenVaultPassword: () -> Unit = {},
    onOpenResolveQuarantine: (String) -> Unit = {},
    onNewDocumentCreated: ((Uri) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val filePickerUnavailable = stringResource(R.string.file_picker_unavailable)

    val enabled by KdbxSyncSettings.enabledFlow(context).collectAsState(false)
    val documentUri by KdbxSyncSettings.documentUriFlow(context).collectAsState("")
    val lastSync by KdbxSyncSettings.lastSyncFlow(context).collectAsState(0L)
    val status by KdbxSyncSettings.statusFlow(context).collectAsState("")
    val error by KdbxSyncSettings.errorFlow(context).collectAsState("")
    val quarantine by KdbxSyncSettings.quarantineFlow(context).collectAsState("")
    val quarantineAt by KdbxSyncSettings.quarantineAtFlow(context).collectAsState(0L)

    // Observe the helper's revision so popping the dialog route immediately updates the row.
    val passwordRevision by KdbxPasswordHelper.revision.collectAsState()
    val passwordSaved = passwordRevision >= 0L && KdbxPasswordHelper(context).isKeyGenerated()

    fun takeUriPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.onFailure { Log.dev(KDBX_SYNC_SECTION_TAG, "Could not persist SAF URI permission", it) }
    }

    fun persistPermission(uri: Uri) {
        takeUriPermission(uri)
        scope.launch { KdbxSyncSettings.setDocumentUri(context, uri.toString()) }
    }

    fun handleCreatedDocument(uri: Uri) {
        takeUriPermission(uri)
        val callback = onNewDocumentCreated
        if (callback != null) {
            callback(uri)
        } else {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.vayunmathur.passwords.sync.prepareNewKdbxFile(
                    context,
                    com.vayunmathur.passwords.data.PasswordRepository.get(context),
                    uri.toString(),
                )
            }
        }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::persistPermission)
    }
    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> uri?.let(::handleCreatedDocument) }

    val lastSyncText = if (lastSync == 0L) null else formatSyncTimestamp(context, lastSync)
    val quarantineAtText = if (quarantineAt == 0L) null else formatSyncTimestamp(context, quarantineAt)

    KdbxSyncSection(
        state = KdbxSyncUiState(
            enabled = enabled,
            documentUri = documentUri,
            lastSyncText = lastSyncText,
            status = status,
            error = error,
            quarantine = quarantine,
            quarantineAtText = quarantineAtText,
            passwordSaved = passwordSaved,
        ),
        onToggleEnabled = { checked ->
            scope.launch {
                KdbxSyncSettings.setEnabled(context, checked)
                if (checked) {
                    KdbxSyncScheduler.schedulePeriodic(context)
                    KdbxSyncScheduler.syncNow(context)
                } else {
                    KdbxSyncScheduler.cancel(context)
                }
            }
        },
        onChooseFile = {
            try {
                openLauncher.launch(arrayOf("application/octet-stream", "application/x-keepass", "*/*"))
            } catch (expected: ActivityNotFoundException) {
                Log.error(KDBX_SYNC_SECTION_TAG, "No file picker available for KDBX sync", expected)
                messenger.show(filePickerUnavailable)
            }
        },
        onCreateFile = {
            try {
                createLauncher.launch("passwords.kdbx")
            } catch (expected: ActivityNotFoundException) {
                Log.error(KDBX_SYNC_SECTION_TAG, "No file picker available for KDBX sync", expected)
                messenger.show(filePickerUnavailable)
            }
        },
        onOpenVaultPassword = onOpenVaultPassword,
        onOpenResolveQuarantine = onOpenResolveQuarantine,
        onSyncNow = { KdbxSyncScheduler.syncNow(context) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KdbxSyncSection(
    state: KdbxSyncUiState,
    onToggleEnabled: (Boolean) -> Unit = {},
    onChooseFile: () -> Unit = {},
    onCreateFile: () -> Unit = {},
    onOpenVaultPassword: () -> Unit = {},
    onOpenResolveQuarantine: (String) -> Unit = {},
    onSyncNow: () -> Unit = {},
) {
    val chooseFileLabel = stringResource(R.string.sync_choose_file)
    val createFileLabel = stringResource(R.string.sync_create_file)

    SettingsSection(title = stringResource(R.string.sync_section)) {
        SettingsSwitchRow(
            title = stringResource(R.string.sync_enable),
            supportingText = stringResource(R.string.sync_enable_description),
            checked = state.enabled,
            onCheckedChange = onToggleEnabled,
        )
        SettingsDivider()

        SettingsMenuRow(
            title = stringResource(R.string.sync_file),
            supportingText = state.documentUri.ifBlank { stringResource(R.string.sync_file_none) },
            items = listOf(FileAction.CHOOSE, FileAction.CREATE),
            itemLabel = { action ->
                when (action) {
                    FileAction.CHOOSE -> chooseFileLabel
                    FileAction.CREATE -> createFileLabel
                }
            },
            onItemClick = { action ->
                when (action) {
                    FileAction.CHOOSE -> onChooseFile()
                    FileAction.CREATE -> onCreateFile()
                }
            },
        )
        SettingsDivider()

        SettingsRow(
            title = stringResource(R.string.sync_vault_password),
            supportingText = stringResource(
                if (state.passwordSaved) R.string.saved else R.string.sync_vault_password_unset,
            ),
            onClick = onOpenVaultPassword,
        )
        SettingsDivider()

        SettingsRow(
            title = stringResource(R.string.sync_last),
            supportingText = state.lastSyncText ?: stringResource(R.string.sync_never),
        )
        syncErrorText(state.status, state.error)?.let { message ->
            SettingsFooter(
                text = message,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
        SettingsDivider()

        if (state.status == KdbxSyncSettings.STATUS_QUARANTINED) {
            QuarantineSection(
                quarantinedAtText = state.quarantineAtText,
                onResolveKeepFile = { onOpenResolveQuarantine(state.quarantine) },
            )
            SettingsDivider()
        }

        SettingsRow(
            title = stringResource(R.string.sync_now),
            enabled = state.enabled,
            onClick = onSyncNow,
        )
    }
}

private enum class FileAction { CHOOSE, CREATE }

private fun formatSyncTimestamp(context: android.content.Context, epochMs: Long): String =
    DateFormat.getMediumDateFormat(context).format(Date(epochMs)) + " " +
        DateFormat.getTimeFormat(context).format(Date(epochMs))

@Composable
private fun syncErrorText(status: String, error: String): String? {
    if (status == KdbxSyncSettings.STATUS_QUARANTINED) {
        return stringResource(R.string.sync_error_quarantined)
    }
    if (status != KdbxSyncSettings.STATUS_ERROR) return null
    return when (error) {
        "file_missing" -> stringResource(R.string.sync_error_file_missing)
        "wrong_password" -> stringResource(R.string.sync_error_wrong_password)
        "verify_failed" -> stringResource(R.string.sync_error_verify_failed)
        else -> stringResource(R.string.sync_error_generic, error)
    }
}

@Composable
private fun QuarantineSection(
    quarantinedAtText: String?,
    onResolveKeepFile: () -> Unit,
) {
    val supporting = quarantinedAtText?.let {
        stringResource(R.string.sync_quarantine_description, it)
    }

    SettingsRow(
        title = stringResource(R.string.sync_quarantine_title),
        supportingText = supporting,
        onClick = onResolveKeepFile,
    )
}
