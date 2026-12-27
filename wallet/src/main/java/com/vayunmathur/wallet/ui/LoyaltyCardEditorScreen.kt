package com.vayunmathur.wallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.LoyaltyCardDraft
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.BarcodeValidationError
import com.vayunmathur.wallet.domain.CardColors
import com.vayunmathur.wallet.domain.PassKind
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import com.vayunmathur.wallet.domain.isoToDateInput
import com.vayunmathur.wallet.domain.parseUserExpiryDate

/** Form to create or edit an offline loyalty, membership, or gift card with live barcode preview. */
@Composable
fun LoyaltyCardEditorScreen(
    existingPass: Pass?,
    initialBarcode: String,
    initialFormat: String,
    onNavigateBack: () -> Unit,
    onSave: (LoyaltyCardDraft) -> Unit,
    onScanBarcode: (() -> Unit)? = null,
) {
    val startKey = existingPass?.id ?: "$initialBarcode:$initialFormat"
    var storeName by rememberSaveable(startKey) { mutableStateOf(existingPass?.organizationName.orEmpty()) }
    var cardNumber by rememberSaveable(startKey) {
        mutableStateOf(existingPass?.barcodeMessage?.ifBlank { initialBarcode } ?: initialBarcode)
    }
    var formatName by rememberSaveable(startKey) {
        mutableStateOf(
            WalletBarcodeFormat.fromStorageCode(existingPass?.barcodeFormat ?: initialFormat).name,
        )
    }
    var accentRgb by rememberSaveable(startKey) {
        mutableStateOf(
            existingPass?.backgroundColor?.ifBlank { CardColors.DEFAULT_LOYALTY_RGB } ?: CardColors.DEFAULT_LOYALTY_RGB,
        )
    }
    var kindName by rememberSaveable(startKey) {
        mutableStateOf(existingPass?.kind?.ifBlank { PassKind.STORE_CARD.name } ?: PassKind.STORE_CARD.name)
    }
    var balance by rememberSaveable(startKey) { mutableStateOf(existingPass?.balance.orEmpty()) }
    var expiryInput by rememberSaveable(startKey) {
        mutableStateOf(existingPass?.expirationDate?.let(::isoToDateInput).orEmpty())
    }
    var notes by rememberSaveable(startKey) { mutableStateOf(existingPass?.notes.orEmpty()) }

    val selectedFormat = remember(formatName) { WalletBarcodeFormat.valueOf(formatName) }
    val selectedKind =
        remember(kindName) { PassKind.entries.firstOrNull { it.name == kindName } ?: PassKind.STORE_CARD }
    val barcodeError =
        remember(selectedFormat, cardNumber) {
            if (cardNumber.isBlank()) null else selectedFormat.validate(cardNumber)
        }
    val expiryValid = remember(expiryInput) { parseUserExpiryDate(expiryInput) != null }
    val canSave = storeName.isNotBlank() && cardNumber.isNotBlank() && barcodeError == null && expiryValid

    val title =
        if (existingPass == null) {
            stringResource(R.string.loyalty_editor_new_title)
        } else {
            stringResource(R.string.loyalty_editor_edit_title)
        }

    DetailScaffold(
        title = title,
        onNavigateBack = onNavigateBack,
        actions = {
            if (onScanBarcode != null) {
                IconButton(onClick = onScanBarcode) { IconQrCode() }
            }
        },
    ) {
        OutlinedTextField(
            value = storeName,
            onValueChange = { storeName = it },
            label = { Text(stringResource(R.string.loyalty_field_store)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = cardNumber,
            onValueChange = { cardNumber = it },
            label = { Text(stringResource(R.string.loyalty_field_number)) },
            singleLine = true,
            isError = barcodeError != null,
            supportingText = barcodeError?.let { err -> { Text(barcodeErrorMessage(err)) } },
            modifier = Modifier.fillMaxWidth(),
        )
        DetailSection(title = stringResource(R.string.loyalty_field_format)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(WalletBarcodeFormat.entries, key = { it.name }) { fmt ->
                    val selected = fmt == selectedFormat
                    FilterChip(
                        selected = selected,
                        onClick = { formatName = fmt.name },
                        leadingIcon = if (selected) ({ IconCheck() }) else null,
                        label = { Text(fmt.displayName) },
                    )
                }
            }
        }
        if (cardNumber.isNotBlank() && barcodeError == null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    PassBarcode(format = selectedFormat.storageCode, message = cardNumber.trim())
                }
            }
        }
        DetailSection(title = stringResource(R.string.loyalty_field_color)) {
            AccentColorRow(selectedRgb = accentRgb, onSelect = { accentRgb = it })
        }
        DetailSection(title = stringResource(R.string.loyalty_field_category)) {
            CategoryChoiceRow(selectedKind = selectedKind, onSelect = { kindName = it.name })
        }
        OutlinedTextField(
            value = balance,
            onValueChange = { balance = it },
            label = { Text(stringResource(R.string.loyalty_field_balance)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = expiryInput,
            onValueChange = { expiryInput = it },
            label = { Text(stringResource(R.string.loyalty_field_expiry)) },
            singleLine = true,
            isError = !expiryValid,
            supportingText = if (!expiryValid) ({ Text(stringResource(R.string.loyalty_error_expiry)) }) else null,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text(stringResource(R.string.loyalty_field_notes)) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                onSave(
                    LoyaltyCardDraft(
                        existingPassId = existingPass?.id,
                        storeName = storeName,
                        cardNumber = cardNumber,
                        format = selectedFormat,
                        accentRgb = accentRgb,
                        kind = selectedKind,
                        balance = balance,
                        expiryDateInput = expiryInput,
                        notes = notes,
                    ),
                )
            },
            enabled = canSave,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        ) {
            Text(stringResource(R.string.wallet_save))
        }
    }
}

@Composable
private fun AccentColorRow(
    selectedRgb: String,
    onSelect: (String) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(CardColors.palette, key = { it.id }) { color ->
            val isSelected = color.rgbString == selectedRgb
            val desc = stringResource(R.string.loyalty_color_option, color.id)
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(color.argb))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color =
                                if (isSelected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            shape = CircleShape,
                        ).clickable { onSelect(color.rgbString) }
                        .semantics {
                            contentDescription = desc
                            selected = isSelected
                        },
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) IconCheck(Modifier.size(20.dp), tint = Color.White)
            }
        }
    }
}

@Composable
private fun CategoryChoiceRow(
    selectedKind: PassKind,
    onSelect: (PassKind) -> Unit,
) {
    val options =
        listOf(
            PassKind.STORE_CARD to stringResource(R.string.filter_loyalty),
            PassKind.COUPON to stringResource(R.string.pass_kind_coupon),
            PassKind.GENERIC to stringResource(R.string.pass_kind_generic),
        )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (kind, label) ->
            FilterChip(
                selected = kind == selectedKind,
                onClick = { onSelect(kind) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun barcodeErrorMessage(error: BarcodeValidationError): String =
    when (error) {
        BarcodeValidationError.EMPTY -> ""
        BarcodeValidationError.DIGITS_ONLY -> stringResource(R.string.loyalty_error_barcode_digits)
        BarcodeValidationError.WRONG_LENGTH -> stringResource(R.string.loyalty_error_barcode_length)
        BarcodeValidationError.BAD_CHECK_DIGIT -> stringResource(R.string.loyalty_error_barcode_checksum)
        BarcodeValidationError.EVEN_DIGITS_REQUIRED -> stringResource(R.string.loyalty_error_barcode_even)
        BarcodeValidationError.UNSUPPORTED_CHARACTERS -> stringResource(R.string.loyalty_error_barcode_chars)
    }
