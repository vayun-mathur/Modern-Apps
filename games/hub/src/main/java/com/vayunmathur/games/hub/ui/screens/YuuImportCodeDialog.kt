package com.vayunmathur.games.hub.ui.screens

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.YuuShareCode
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.ui.components.YuuPortrait
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.IconPaste
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Offline share-code import dialog route: pastes, validates, previews, and imports a Yuu. */
@Composable
fun YuuImportCodeDialog(
    onImport: (String, YuuFaceConfig) -> Unit,
    onDismiss: () -> Unit,
    initialCode: String = "",
) {
    val context = LocalContext.current
    var codeText by rememberSaveable { mutableStateOf(initialCode) }
    val decoded = if (codeText.isBlank()) null else YuuShareCode.decode(codeText)
    val showError = codeText.isNotBlank() && decoded == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.yuu_import_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.yuu_import_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = codeText,
                    onValueChange = { codeText = it },
                    label = { Text(stringResource(R.string.yuu_share_code_label)) },
                    isError = showError,
                    supportingText =
                        if (showError) {
                            { Text(stringResource(R.string.yuu_import_invalid)) }
                        } else {
                            null
                        },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        val clip = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)
                        if (!clip.isNullOrBlank()) {
                            codeText = clip.toString()
                        }
                    },
                ) {
                    IconPaste()
                    Text(stringResource(R.string.yuu_paste_code))
                }
                if (decoded != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        YuuPortrait(
                            config = decoded.config,
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = decoded.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.yuu_import_ready),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = decoded != null,
                onClick = {
                    val payload = decoded ?: return@Button
                    onImport(payload.name, payload.config)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.yuu_import_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
