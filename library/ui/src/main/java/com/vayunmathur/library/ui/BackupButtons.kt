package com.vayunmathur.library.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.BackupFormat
import com.vayunmathur.library.util.DbBackupCodec
import com.vayunmathur.library.util.ZipBackupFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@Composable
fun BackupButtons(
    dbConfigs: List<Pair<String, String>> = emptyList(),
    datastoreNames: List<String> = emptyList(),
    prefNames: List<String> = emptyList(),
    extraFiles: List<File> = emptyList(),
    extraFilesMapping: Map<String, File> = extraFiles.associateBy { it.name },
    dbCodec: DbBackupCodec? = null,
) {
    BackupButtons(
        format = ZipBackupFormat(dbConfigs, datastoreNames, prefNames, extraFiles, extraFilesMapping, dbCodec)
    )
}

@Composable
fun BackupButtons(format: BackupFormat) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // True while an export/import is running on Dispatchers.IO: buttons are
    // disabled (a second tap cannot re-enter) and a progress indicator shows.
    // Held as a State object (not a delegated var) so the activity-result
    // callbacks below read the live value, not a composition-time snapshot.
    val busyState = remember { mutableStateOf(false) }
    val busy = busyState.value
    var showPasswordDialog by rememberSaveable { mutableStateOf<PasswordDialogAction?>(null) }
    var showImportWarning by rememberSaveable { mutableStateOf(false) }
    var passwordText by remember { mutableStateOf("") }
    var pendingExportUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var pendingImportUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(format.mimeType)
    ) { uri ->
        uri?.let {
            if (format.needsPassword) {
                pendingExportUri = it
                passwordText = ""
                showPasswordDialog = PasswordDialogAction.EXPORT
            } else if (!busyState.value) {
                busyState.value = true
                scope.launch(Dispatchers.IO) {
                    try { runExport(context, format, null, it) } finally { busyState.value = false }
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            if (format.needsPassword) {
                pendingImportUri = it
                passwordText = ""
                showPasswordDialog = PasswordDialogAction.IMPORT
            } else if (!busyState.value) {
                busyState.value = true
                scope.launch(Dispatchers.IO) {
                    try { runImport(context, format, null, it) } finally { busyState.value = false }
                }
            }
        }
    }

    if (showPasswordDialog != null) {
        val dialogTitle =
            if (showPasswordDialog == PasswordDialogAction.EXPORT) {
                stringResource(R.string.backup_dialog_title_export)
            } else {
                stringResource(R.string.backup_dialog_title_import)
            }
        AlertDialog(
            onDismissRequest = { showPasswordDialog = null },
            modifier = Modifier.semantics { paneTitle = dialogTitle },
            title = { Text(dialogTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(stringResource(R.string.backup_password_prompt))
                    OutlinedTextField(
                        value = passwordText,
                        onValueChange = { passwordText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pw = passwordText
                        val action = showPasswordDialog
                        showPasswordDialog = null
                        if (busyState.value) return@TextButton
                        busyState.value = true
                        scope.launch(Dispatchers.IO) {
                            try {
                            when (action) {
                                PasswordDialogAction.EXPORT -> pendingExportUri?.let { uri ->
                                    runExport(context, format, pw, uri)
                                    pendingExportUri = null
                                }
                                PasswordDialogAction.IMPORT -> pendingImportUri?.let { uri ->
                                    runImport(context, format, pw, uri)
                                    pendingImportUri = null
                                }
                                null -> {}
                            }
                            } finally { busyState.value = false }
                        }
                    },
                    enabled = passwordText.isNotEmpty() && !busy
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (showImportWarning) {
        ConfirmDialog(
            title = stringResource(R.string.backup_import_warning_title),
            message = stringResource(R.string.backup_import_warning_message),
            confirmLabel = stringResource(R.string.continue_label),
            dismissLabel = stringResource(R.string.cancel),
            destructive = true,
            onConfirm = {
                launchDocumentPicker(context) { importLauncher.launch(arrayOf(format.mimeType)) }
            },
            onDismiss = { showImportWarning = false },
        )
    }

    Row {
        IconButton(
            onClick = {
                if (!busy) {
                    launchDocumentPicker(context) { exportLauncher.launch(format.defaultFileName) }
                }
            },
            enabled = !busy,
        ) {
            IconBackup()
        }
        IconButton(
            onClick = {
                if (!busy) {
                    showImportWarning = true
                }
            },
            enabled = !busy,
        ) {
            IconRestore()
        }
        if (busy) {
            LoadingIndicator(modifier = Modifier.size(24.dp).align(Alignment.CenterVertically))
        }
    }
}

private enum class PasswordDialogAction { EXPORT, IMPORT }

/** Long enough for the import message to be read before the process goes away. */
private const val RESTART_DELAY_MS = 1500L

private fun launchDocumentPicker(
    context: android.content.Context,
    launch: () -> Unit,
) {
    try {
        launch()
    } catch (e: ActivityNotFoundException) {
        Log.status("BackupButtons", "No document picker available", e)
        AppMessages.show(context.getString(R.string.no_app_found))
    } catch (e: SecurityException) {
        Log.status("BackupButtons", "Document picker launch denied", e)
        AppMessages.show(context.getString(R.string.no_app_found))
    }
}

private fun relaunch(context: android.content.Context) {
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
        intent.addFlags(
            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
        )
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.error("BackupButtons", "Unable to relaunch after restore", e)
            AppMessages.show(context.getString(R.string.no_app_found))
            return
        } catch (e: SecurityException) {
            Log.error("BackupButtons", "Security denial relaunching after restore", e)
            AppMessages.show(context.getString(R.string.no_app_found))
            return
        }
    }
    Runtime.getRuntime().exit(0)
}

// Broad catch is deliberate: export/import cross arbitrary content providers and
// format plugins, and every failure mode is logged and messaged below.
@Suppress("TooGenericExceptionCaught")
private suspend fun runExport(
    context: android.content.Context,
    format: BackupFormat,
    password: String?,
    uri: android.net.Uri
) {
    try {
        val os = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("Unable to open backup output stream")
        os.use { format.export(context, password, it) }
        withContext(Dispatchers.Main) {
            AppMessages.show(context.getString(R.string.backup_export_success))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.error("BackupButtons", "Export FAILED", e)
        withContext(Dispatchers.Main) {
            AppMessages.show(context.getString(R.string.backup_export_failed_format, e.message))
        }
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun runImport(
    context: android.content.Context,
    format: BackupFormat,
    password: String?,
    uri: android.net.Uri
) {
    try {
        val isStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open backup input stream")
        isStream.use { format.import(context, password, it) }
        withContext(Dispatchers.Main) {
            AppMessages.show(context.getString(R.string.backup_import_success))
        }
        // DataStore and Room assume exclusive ownership of their files and keep the contents
        // cached, so a live process neither picks up the files the import just replaced nor stops
        // writing the pre-restore state back over them - which silently undid the restore before
        // the user got round to restarting (#548). Give the message a moment, then relaunch.
        delay(RESTART_DELAY_MS)
        withContext(Dispatchers.Main) { relaunch(context) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.error("BackupButtons", "Import FAILED", e)
        withContext(Dispatchers.Main) {
            AppMessages.show(context.getString(R.string.backup_import_failed_format, e.message))
        }
    }
}
