package com.vayunmathur.wallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassSource
import com.vayunmathur.wallet.domain.parseRgbColor
import com.vayunmathur.wallet.platform.PassDetailActions

/** Top summary card on [PassDetailScreen]: accent strip, metadata, trust badge, and tap-to-zoom barcode. */
@Composable
fun PassSummaryCard(
    pass: Pass,
    expired: Boolean,
    actions: PassDetailActions,
) {
    val accentColor = remember(pass.backgroundColor) { parseRgbColor(pass.backgroundColor) }
    val copyCodeLabel = stringResource(R.string.barcode_copy_code)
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
            if (pass.balance.isNotBlank()) {
                Text(stringResource(R.string.pass_balance, pass.balance), style = MaterialTheme.typography.titleSmall)
            }
            if (pass.cardPin.isNotBlank()) {
                MaskedFieldRow(
                    label = stringResource(R.string.card_pin_label),
                    rawValue = pass.cardPin,
                    onCopy = actions.onCopyValue,
                )
            }
            if (pass.membershipTier.isNotBlank()) {
                Text("${stringResource(R.string.card_tier_label)}: ${pass.membershipTier}")
            }
            if (pass.memberSinceDate.isNotBlank()) {
                Text("${stringResource(R.string.card_member_since_label)}: ${pass.memberSinceDate}")
            }
            Text(trustBadgeText(pass), style = MaterialTheme.typography.bodySmall)
            if (expired) {
                Text(stringResource(R.string.pass_expired), color = MaterialTheme.colorScheme.error)
            }
            if (pass.relevantDate.isNotBlank()) Text(stringResource(R.string.pass_relevant, pass.relevantDate))
            if (pass.expirationDate.isNotBlank()) Text(stringResource(R.string.pass_expires, pass.expirationDate))
            if (pass.barcodeMessage.isNotBlank()) {
                PassBarcode(
                    format = pass.barcodeFormat,
                    message = pass.barcodeMessage,
                    onClick = { actions.onZoomBarcode(pass) },
                )
                Text(
                    stringResource(R.string.pass_barcode_tap_zoom),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.pass_barcode_message, pass.barcodeMessage),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    AssistChip(
                        onClick = { actions.onCopyValue(copyCodeLabel, pass.barcodeMessage) },
                        leadingIcon = { IconCopy(Modifier.size(16.dp)) },
                        label = { Text(copyCodeLabel) },
                    )
                }
            }
        }
    }
}

@Composable
private fun trustBadgeText(pass: Pass): String =
    when (pass.source) {
        PassSource.LOYALTY_CARD.name -> stringResource(R.string.trust_local_card)
        PassSource.BCBP_BOARDING_PASS.name -> stringResource(R.string.trust_scanned_bcbp)
        else ->
            if (pass.trust == "VERIFIED_MANIFEST") {
                stringResource(R.string.trust_verified)
            } else {
                stringResource(R.string.trust_unverified)
            }
    }
