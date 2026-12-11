package com.vayunmathur.office.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.office.R
import com.vayunmathur.office.platform.OfficeViewModel

@Composable
fun SettingsDialog(
    autoSave: Boolean,
    autoSaveInterval: Int,
    defaultFontSize: Float,
    documentThemeMode: OfficeViewModel.DocumentThemeMode = OfficeViewModel.DocumentThemeMode.UNCHANGED,
    onSave: (
        autoSave: Boolean,
        interval: Int,
        fontSize: Float,
        documentThemeMode: OfficeViewModel.DocumentThemeMode,
    ) -> Unit = { _, _, _, _ -> },
    onDismiss: () -> Unit,
) {
    var autoSaveEnabled by rememberSaveable(autoSave) { mutableStateOf(autoSave) }
    var interval by rememberSaveable(autoSaveInterval) { mutableStateOf(autoSaveInterval.toString()) }
    var fontSize by rememberSaveable(defaultFontSize) { mutableFloatStateOf(defaultFontSize) }
    var themeMode by rememberSaveable(documentThemeMode) { mutableStateOf(documentThemeMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(UiR.string.settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.auto_save), modifier = Modifier.weight(1f))
                    TextButton(onClick = { autoSaveEnabled = !autoSaveEnabled }) {
                        Text(
                            if (autoSaveEnabled) stringResource(R.string.on) else stringResource(UiR.string.off),
                            color = if (autoSaveEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                if (autoSaveEnabled) {
                    TextField(
                        value = interval,
                        onValueChange = { interval = it },
                        label = { Text(stringResource(R.string.interval_seconds)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.default_font_size_pt, fontSize.toInt()))
                com.vayunmathur.library.ui.Slider(
                    value = fontSize,
                    onValueChange = { fontSize = it },
                    valueRange = 8f..48f,
                )
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.document_theme), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.document_theme_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Column(Modifier.selectableGroup()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .selectable(
                                selected = themeMode == OfficeViewModel.DocumentThemeMode.UNCHANGED,
                                role = Role.RadioButton,
                                onClick = { themeMode = OfficeViewModel.DocumentThemeMode.UNCHANGED },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.document_theme_unchanged),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        androidx.compose.material3.RadioButton(
                            selected = themeMode == OfficeViewModel.DocumentThemeMode.UNCHANGED,
                            onClick = null,
                        )
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .selectable(
                                selected = themeMode == OfficeViewModel.DocumentThemeMode.FOLLOW_SYSTEM,
                                role = Role.RadioButton,
                                onClick = { themeMode = OfficeViewModel.DocumentThemeMode.FOLLOW_SYSTEM },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.document_theme_follow_system),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        androidx.compose.material3.RadioButton(
                            selected = themeMode == OfficeViewModel.DocumentThemeMode.FOLLOW_SYSTEM,
                            onClick = null,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(autoSaveEnabled, interval.trim().toIntOrNull()?.coerceAtLeast(1) ?: 60, fontSize, themeMode)
                onDismiss()
            }) { Text(stringResource(UiR.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}

// Backwards-compatible overload for callers that haven't migrated to documentThemeMode yet
@Composable
fun SettingsDialog(
    autoSave: Boolean,
    autoSaveInterval: Int,
    defaultFontSize: Float,
    onSave: (autoSave: Boolean, interval: Int, fontSize: Float) -> Unit,
    onDismiss: () -> Unit,
) {
    SettingsDialog(
        autoSave = autoSave,
        autoSaveInterval = autoSaveInterval,
        defaultFontSize = defaultFontSize,
        documentThemeMode = OfficeViewModel.DocumentThemeMode.UNCHANGED,
        onSave = { a, i, f, _ -> onSave(a, i, f) },
        onDismiss = onDismiss,
    )
}
