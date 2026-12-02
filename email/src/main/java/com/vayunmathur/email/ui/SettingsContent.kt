package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.email.R
import com.vayunmathur.email.data.BlockedSender
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/** Stateless settings slice, rendered by previews with fixed accounts. */
@Composable
fun SettingsContent(
    accounts: List<EmailAccount>,
    blocked: List<BlockedSender>,
    loadRemoteImages: Boolean,
    onLoadRemoteImagesChange: (Boolean) -> Unit,
    onSaveSignature: (String, String) -> Unit,
    onAllowInsecureChange: (String, Boolean) -> Unit,
    onUnblock: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.reading), style = MaterialTheme.typography.titleMedium)
        SettingsSwitchRow(
            title = stringResource(R.string.load_remote_images),
            supportingText = stringResource(R.string.load_remote_images_summary),
            checked = loadRemoteImages,
            onCheckedChange = onLoadRemoteImagesChange,
        )
        HorizontalDivider()
        Text(stringResource(R.string.signatures), style = MaterialTheme.typography.titleMedium)
        if (accounts.isEmpty()) {
            Text(stringResource(R.string.select_account))
        }
        accounts.forEach { acc ->
            var sig by remember(acc.email) { mutableStateOf(acc.signature) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(acc.email, style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = sig,
                    onValueChange = { sig = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    placeholder = { Text(stringResource(R.string.your_signature)) },
                )
                Button(
                    onClick = { onSaveSignature(acc.email, sig) },
                    modifier = Modifier.align(Alignment.End),
                ) { Text(stringResource(UiR.string.save)) }
                SettingsSwitchRow(
                    title = stringResource(R.string.allow_insecure_certificates),
                    supportingText = stringResource(R.string.allow_insecure_certificates_summary),
                    checked = acc.allowInsecureCertificates,
                    onCheckedChange = { onAllowInsecureChange(acc.email, it) },
                )
            }
            HorizontalDivider()
        }
        Text(stringResource(R.string.blocked_senders), style = MaterialTheme.typography.titleMedium)
        if (blocked.isEmpty()) {
            Text(stringResource(R.string.none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        blocked.forEach { b ->
            ListItem(
                content = { Text(b.address) },
                trailingContent = {
                    TextButton(onClick = { onUnblock(b.address) }) { Text(stringResource(R.string.unblock)) }
                },
            )
            HorizontalDivider()
        }
    }
}
