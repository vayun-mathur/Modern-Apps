package com.vayunmathur.remote.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.TvQuickApps

/** Dialog route for launching Google TV apps via `RemoteAppLinkLaunchRequest`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsDialog(
    onLaunchApp: (name: String, appLink: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var customUrl by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.apps_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TvQuickApps.PRESETS.forEach { preset ->
                        FilledTonalButton(
                            onClick = { onLaunchApp(preset.name, preset.appLink) },
                        ) {
                            Text(preset.name)
                        }
                    }
                }
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text(stringResource(R.string.apps_custom_label)) },
                    placeholder = { Text(stringResource(R.string.apps_custom_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val url = customUrl.trim()
                    if (url.isNotEmpty()) onLaunchApp(url, url)
                },
                enabled = customUrl.isNotBlank(),
            ) {
                Text(stringResource(R.string.apps_action_open))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}
