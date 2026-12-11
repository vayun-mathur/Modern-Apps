package com.vayunmathur.wallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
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
    nowMs: Long = System.currentTimeMillis(),
) {
    val shareDesc = stringResource(R.string.pass_share)
    val deleteDesc = stringResource(R.string.pass_delete)
    DetailScaffold(
        title = pass?.logoText?.ifBlank { pass.description }?.ifBlank { pass.organizationName } ?: "",
        onNavigateBack = onNavigateBack,
        actions = {
            if (pass != null) {
                IconButton(
                    onClick = { onShare(pass) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = shareDesc },
                ) { IconShare() }
                IconButton(
                    onClick = { onDelete(pass) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = deleteDesc },
                ) { IconDelete() }
            }
        },
    ) {
        if (pass == null) {
            Text(stringResource(R.string.pass_not_found))
        } else {
            PassDetailBody(pass = pass, decodeFields = decodeFields, nowMs = nowMs)
        }
    }
}

@Composable
private fun PassDetailBody(
    pass: Pass,
    decodeFields: (String) -> List<PassField>,
    nowMs: Long,
) {
    val expired = isExpired(pass.expirationDate, nowMs)
    val front =
        remember(pass.id, pass.primaryFieldsJson, pass.secondaryFieldsJson, pass.auxiliaryFieldsJson) {
            decodeFields(pass.primaryFieldsJson) +
                decodeFields(pass.secondaryFieldsJson) +
                decodeFields(pass.auxiliaryFieldsJson)
        }
    val back = remember(pass.id, pass.backFieldsJson) { decodeFields(pass.backFieldsJson) }

    Column(
        modifier = Modifier.alpha(if (expired) 0.6f else 1f),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PassSummaryCard(pass = pass, expired = expired)
        if (front.isNotEmpty()) {
            PassFieldsSection(title = stringResource(R.string.pass_details), fields = front)
        }
        if (back.isNotEmpty()) {
            PassFieldsSection(title = stringResource(R.string.pass_back_fields), fields = back)
        }
    }
}

@Composable
private fun PassSummaryCard(
    pass: Pass,
    expired: Boolean,
) {
    val accentColor = remember(pass.backgroundColor) { parseRgbColor(pass.backgroundColor) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (accentColor != null) {
                Box(
                    modifier =
                        Modifier
                            .size(width = 48.dp, height = 6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(accentColor)),
                )
            }
            Text(pass.organizationName, style = MaterialTheme.typography.titleMedium)
            if (pass.description.isNotBlank()) Text(pass.description)
            Text(
                if (pass.trust == "VERIFIED_MANIFEST") {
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
            if (pass.relevantDate.isNotBlank()) {
                Text(stringResource(R.string.pass_relevant, pass.relevantDate))
            }
            if (pass.expirationDate.isNotBlank()) {
                Text(stringResource(R.string.pass_expires, pass.expirationDate))
            }
            if (pass.barcodeMessage.isNotBlank()) {
                PassBarcode(pass.barcodeFormat, pass.barcodeMessage)
                Text(
                    stringResource(R.string.pass_barcode_message, pass.barcodeMessage),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun PassFieldsSection(
    title: String,
    fields: List<PassField>,
) {
    DetailSection(title = title) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                fields.forEach { field -> FieldRow(field) }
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
