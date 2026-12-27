package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconFile
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.IconStore
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R

/**
 * Floating action button with a compact add menu for scanning a barcode or
 * boarding pass, adding a loyalty card manually, or importing a `.pkpass` file.
 */
@Composable
fun AddPassFabMenu(
    onScanBarcode: () -> Unit,
    onAddLoyaltyCard: () -> Unit,
    onImportPkPass: () -> Unit,
    initialExpanded: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(initialExpanded) }
    Box {
        FloatingActionButton(onClick = { expanded = !expanded }) { IconAdd() }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.wallet_add_scan)) },
                leadingIcon = { IconQrCode() },
                onClick = {
                    expanded = false
                    onScanBarcode()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.wallet_add_loyalty)) },
                leadingIcon = { IconStore() },
                onClick = {
                    expanded = false
                    onAddLoyaltyCard()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.wallet_add_import_pkpass)) },
                leadingIcon = { IconFile() },
                onClick = {
                    expanded = false
                    onImportPkPass()
                },
            )
        }
    }
}
