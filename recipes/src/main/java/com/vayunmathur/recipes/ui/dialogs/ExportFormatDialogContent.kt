package com.vayunmathur.recipes.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.RecipeExportFormat

/** Dialog letting the user pick a portable recipe export format (Cooklang, JSON-LD, or Paprika). */
@Composable
fun ExportFormatDialogContent(
    onPickFormat: (RecipeExportFormat) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormatChoiceButton(
                    label = stringResource(R.string.export_format_cooklang),
                    onClick = { onPickFormat(RecipeExportFormat.COOKLANG) },
                )
                FormatChoiceButton(
                    label = stringResource(R.string.export_format_jsonld),
                    onClick = { onPickFormat(RecipeExportFormat.JSON_LD) },
                )
                FormatChoiceButton(
                    label = stringResource(R.string.export_format_paprika_single),
                    onClick = { onPickFormat(RecipeExportFormat.PAPRIKA_SINGLE) },
                )
                FormatChoiceButton(
                    label = stringResource(R.string.export_format_paprika_archive),
                    onClick = { onPickFormat(RecipeExportFormat.PAPRIKA_ARCHIVE) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun FormatChoiceButton(
    label: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(label)
    }
}
