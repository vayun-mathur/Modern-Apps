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
import com.vayunmathur.library.ui.IconLocalOffer
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.IconStore
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.CardCategory

/** Floating action button menu on the Cards tab for scanning or adding structured cards. */
@Composable
fun AddCardFabMenu(
    onScanBarcode: () -> Unit,
    onAddCard: (CardCategory) -> Unit,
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
                    onAddCard(CardCategory.LOYALTY)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.wallet_add_gift_card)) },
                leadingIcon = { IconLocalOffer() },
                onClick = {
                    expanded = false
                    onAddCard(CardCategory.GIFT_CARD)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.wallet_add_membership)) },
                leadingIcon = { IconPerson() },
                onClick = {
                    expanded = false
                    onAddCard(CardCategory.MEMBERSHIP)
                },
            )
        }
    }
}
