
package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.isExpired
import com.vayunmathur.wallet.domain.parseRgbColor

/** One pass: large barcode, front fields, back fields, share and delete. */
@Composable
fun PassDetailScreen(
    pass: Pass?,
    decodeFields: (String) -> List<PassField>,
    onNavigateBack: () -> Unit,
    onShare: (Pass) -> Unit,
    onDelete: (Pass) -> Unit,
) {
    val current = pass
    DetailScaffold(
        title = current?.logoText?.ifBlank { current.description }?.ifBlank { current.organizationName } ?: "",
        onNavigateBack = onNavigateBack,
        actions = {
            if (current != null) {
                IconButton(onClick = { onShare(current) }) { IconShare() }
                IconButton(onClick = { onDelete(current) }) { IconDelete() }
            }
        },
    ) {
        if (current == null) {
            Text(stringResource(R.string.pass_list_empty))
        } else {
            val expired = isExpired(current.expirationDate, System.currentTimeMillis())
            Column(
                modifier = Modifier.alpha(if (expired) 0.6f else 1f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val bg = parseRgbColor(current.backgroundColor)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (bg != null) {
                            Text(
                                "■",
                                color =
                                    androidx.compose.ui.graphics
                                        .Color(bg),
                            )
                        }
                        Text(current.organizationName, style = MaterialTheme.typography.titleMedium)
                        if (current.description.isNotBlank()) Text(current.description)
                        Text(
                            if (current.trust == "VERIFIED_MANIFEST") {
                                stringResource(R.string.trust_verified)
                            } else {
                                stringResource(R.string.trust_unverified)
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (expired) {
                            Text(
                                stringResource(R.string.pass_expired),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (current.relevantDate.isNotBlank()) {
                            Text(stringResource(R.string.pass_relevant, current.relevantDate))
                        }
                        if (current.expirationDate.isNotBlank()) {
                            Text(stringResource(R.string.pass_expires, current.expirationDate))
                        }
                        if (current.barcodeMessage.isNotBlank()) {
                            PassBarcode(current.barcodeFormat, current.barcodeMessage)
                            Text(
                                stringResource(R.string.pass_barcode_message, current.barcodeMessage),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                val front =
                    decodeFields(current.primaryFieldsJson) +
                        decodeFields(current.secondaryFieldsJson) +
                        decodeFields(current.auxiliaryFieldsJson)
                if (front.isNotEmpty()) {
                    Text(stringResource(R.string.pass_details), style = MaterialTheme.typography.titleMedium)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            front.forEach { field -> FieldRow(field) }
                        }
                    }
                }
                val back = decodeFields(current.backFieldsJson)
                if (back.isNotEmpty()) {
                    Text(stringResource(R.string.pass_back_fields), style = MaterialTheme.typography.titleMedium)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            back.forEach { field -> FieldRow(field) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldRow(field: PassField) {
    ListItem(
        headlineContent = { Text(field.value) },
        supportingContent =
            if (field.label.isNotBlank()) {
                { Text(field.label) }
            } else {
                null
            },
    )
}
