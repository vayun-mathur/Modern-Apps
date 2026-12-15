package com.vayunmathur.todo.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.todo.R
import com.vayunmathur.todo.domain.format.ExportFormat
import com.vayunmathur.todo.platform.TodoViewModel
import kotlinx.coroutines.launch

/** Backup/restore plus import (todo.txt, CSV, iCalendar — detected) and export in each format. */
@Composable
fun DataSettingsSection(viewModel: TodoViewModel, onOpenImportConfirm: () -> Unit = {}) {
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()
    val exported = stringResource(R.string.export_done)
    val nothing = stringResource(R.string.import_nothing)
    val importFailed = stringResource(R.string.import_failed)
    val noFilePicker = stringResource(R.string.file_picker_unavailable)

    val launchers = ExportFormat.entries.associateWith { format ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mimeType)) { uri ->
            uri?.let { viewModel.export(it, format) { messenger.show(exported) } }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val tasks = viewModel.readImport(uri)
            when {
                tasks == null -> messenger.show(importFailed)
                tasks.isEmpty() -> messenger.show(nothing)
                else -> {
                    viewModel.setImportPreview(tasks)
                    onOpenImportConfirm()
                }
            }
        }
    }

    DataSettingsContent(
        onImport = {
            try {
                importLauncher.launch(arrayOf("text/*", "application/octet-stream"))
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "document picker not found for import", e)
                messenger.show(noFilePicker)
            }
        },
        onExport = { format ->
            try {
                launchers.getValue(format).launch("tasks.${format.extension}")
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "document picker not found for export", e)
                messenger.show(noFilePicker)
            }
        },
        backupButtons = { Row(Modifier.padding(horizontal = 16.dp)) { TodoBackupButtons() } },
    )
}

@Composable
internal fun DataSettingsContent(
    onImport: () -> Unit,
    onExport: (ExportFormat) -> Unit,
    backupButtons: @Composable () -> Unit = {},
) {
    backupButtons()
    SettingsRow(
        title = stringResource(R.string.import_tasks),
        supportingText = stringResource(R.string.import_summary),
        onClick = onImport,
    )
    ExportFormat.entries.forEach { format ->
        SettingsRow(
            title = stringResource(exportLabel(format)),
            onClick = { onExport(format) },
        )
    }
}

private fun exportLabel(format: ExportFormat) = when (format) {
    ExportFormat.TODO_TXT -> R.string.export_todo_txt
    ExportFormat.CSV -> R.string.export_csv
    ExportFormat.ICALENDAR -> R.string.export_ics
}

private const val TAG = "DataSettingsSection"
