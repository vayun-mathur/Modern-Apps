package com.vayunmathur.wallet.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.ui.IdentityTypeLabels

/**
 * Dialog route (`Route.ChooseIdentityTypeDialog`, `DialogPage()`) listing all 9 strictly
 * typed identity document types plus optional PDF417 driver's license scanning.
 */
@Composable
fun ChooseIdentityTypeDialog(
    onSelectType: (IdentityDocumentType) -> Unit,
    onScanDriversLicense: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.identity_choose_type_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onScanDriversLicense,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IconQrCode()
                    Text(stringResource(R.string.identity_scan_license_action))
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(IdentityDocumentType.entries, key = { it.name }) { type ->
                        ListItem(
                            headlineContent = { Text(stringResource(IdentityTypeLabels.documentTypeRes(type))) },
                            supportingContent = { Text(stringResource(IdentityTypeLabels.categoryRes(type.category))) },
                            modifier = Modifier.clickable { onSelectType(type) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.pass_cancel))
            }
        },
    )
}
