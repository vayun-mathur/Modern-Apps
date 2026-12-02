package com.vayunmathur.passwords.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SettingsDivider
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.sync.KdbxPasswordHelper
import com.vayunmathur.passwords.sync.KdbxSyncScheduler
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import kotlinx.coroutines.launch
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KdbxSyncSection(
    onOpenVaultPassword: () -> Unit = {},
    onOpenResolveQuarantine: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val enabled by KdbxSyncSettings.enabledFlow(context).collectAsState(false)
    val documentUri by KdbxSyncSettings.documentUriFlow(context).collectAsState("")
    val lastSync by KdbxSyncSettings.lastSyncFlow(context).collectAsState(0L)
    val status by KdbxSyncSettings.statusFlow(context).collectAsState("")
    val error by KdbxSyncSettings.errorFlow(context).collectAsState("")
    val quarantine by KdbxSyncSettings.quarantineFlow(context).collectAsState("")
    val quarantineAt by KdbxSyncSettings.quarantineAtFlow(context).collectAsState(0L)

    // Re-read on every recomposition: the vault-password route writes it, and the
    // settings page must show the saved state when that destination pops.
    val passwordSaved = KdbxPasswordHelper(context).isKeyGenerated()
    var fileMenuExpanded by remember { mutableStateOf(false) }

    fun persistPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        scope.launch { KdbxSyncSettings.setDocumentUri(context, uri.toString()) }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::persistPermission)
    }
    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> uri?.let(::persistPermission) }

    Spacer(Modifier.height(24.dp))

    SettingsSection(title = stringResource(R.string.sync_section)) {
        SettingsSwitchRow(
            title = stringResource(R.string.sync_enable),
            supportingText = stringResource(R.string.sync_enable_description),
            checked = enabled,
            onCheckedChange = { checked ->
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
        )
        SettingsDivider()

        Box {
            SettingsRow(
                title = stringResource(R.string.sync_file),
                supportingText = documentUri.ifBlank { stringResource(R.string.sync_file_none) },
                onClick = { fileMenuExpanded = true },
            )
            DropdownMenu(
                expanded = fileMenuExpanded,
                onDismissRequest = { fileMenuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sync_choose_file)) },
                    onClick = {
                        fileMenuExpanded = false
                        openLauncher.launch(arrayOf("application/octet-stream", "application/x-keepass", "*/*"))
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sync_create_file)) },
                    onClick = {
                        fileMenuExpanded = false
                        createLauncher.launch("passwords.kdbx")
                    },
                )
            }
        }
        SettingsDivider()

        SettingsRow(
            title = stringResource(R.string.sync_vault_password),
            supportingText = stringResource(
                if (passwordSaved) UiR.string.saved else R.string.sync_vault_password_unset,
            ),
            onClick = onOpenVaultPassword,
        )
        SettingsDivider()

        SettingsRow(
            title = stringResource(R.string.sync_last),
            supportingText = syncStatusText(lastSync, status, error),
        )
        SettingsDivider()

        if (status == KdbxSyncSettings.STATUS_QUARANTINED) {
            QuarantineSection(
                reason = quarantine,
                quarantinedAt = quarantineAt,
                onResolveKeepFile = { onOpenResolveQuarantine(quarantine) },
            )
            SettingsDivider()
        }

        SettingsRow(
            title = stringResource(R.string.sync_now),
            enabled = enabled,
            onClick = { KdbxSyncScheduler.syncNow(context) },
        )
    }

}

@Composable
private fun syncStatusText(lastSync: Long, status: String, error: String): String {
    val context = LocalContext.current
    val whenText = if (lastSync == 0L) {
        stringResource(R.string.sync_never)
    } else {
        DateFormat.getMediumDateFormat(context).format(Date(lastSync)) + " " +
            DateFormat.getTimeFormat(context).format(Date(lastSync))
    }
    if (status != KdbxSyncSettings.STATUS_ERROR && status != KdbxSyncSettings.STATUS_QUARANTINED) return whenText
    if (status == KdbxSyncSettings.STATUS_QUARANTINED) {
        return "$whenText\n${stringResource(R.string.sync_error_quarantined)}"
    }
    val reason = when (error) {
        "file_missing" -> stringResource(R.string.sync_error_file_missing)
        "wrong_password" -> stringResource(R.string.sync_error_wrong_password)
        "verify_failed" -> stringResource(R.string.sync_error_verify_failed)
        else -> stringResource(R.string.sync_error_generic, error)
    }
    return "$whenText\n$reason"
}

@Composable
private fun QuarantineSection(
    reason: String,
    quarantinedAt: Long,
    onResolveKeepFile: () -> Unit,
) {
    val context = LocalContext.current
    val whenText = if (quarantinedAt == 0L) {
        ""
    } else {
        DateFormat.getMediumDateFormat(context).format(Date(quarantinedAt)) + " " +
            DateFormat.getTimeFormat(context).format(Date(quarantinedAt))
    }

    SettingsRow(
        title = stringResource(R.string.sync_quarantine_title),
        supportingText = stringResource(R.string.sync_quarantine_description, whenText),
        onClick = onResolveKeepFile,
    )
}
