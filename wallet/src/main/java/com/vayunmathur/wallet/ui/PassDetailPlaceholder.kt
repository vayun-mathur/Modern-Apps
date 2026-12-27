package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R

/** Detail-pane placeholder shown on two-pane tablets/foldables before a pass is selected. */
@Composable
fun PassDetailPlaceholder(
    onImport: () -> Unit,
    onScanBarcode: (() -> Unit)? = null,
    onAddLoyaltyCard: (() -> Unit)? = null,
) {
    DesktopMaxWidthContainer(contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconQrCode(Modifier.size(40.dp))
            Text(
                text = stringResource(R.string.pass_select_prompt),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onImport) {
                Text(stringResource(R.string.pass_import))
            }
            if (onScanBarcode != null) {
                FilledTonalButton(onClick = onScanBarcode) {
                    Text(stringResource(R.string.wallet_add_scan))
                }
            }
            if (onAddLoyaltyCard != null) {
                OutlinedButton(onClick = onAddLoyaltyCard) {
                    Text(stringResource(R.string.wallet_add_loyalty))
                }
            }
        }
    }
}
