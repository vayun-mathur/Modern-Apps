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
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.LoyaltyCardDraft
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.BarcodeValidationError
import com.vayunmathur.wallet.domain.CardCategory
import com.vayunmathur.wallet.domain.CardColors
import com.vayunmathur.wallet.domain.IsoCurrencies
import com.vayunmathur.wallet.domain.MembershipTierPreset
import com.vayunmathur.wallet.domain.PassKind
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import com.vayunmathur.wallet.domain.isoToDateInput

private const val RESULT_KEY_CARD_EXPIRY = "card_editor_expiry"
private const val RESULT_KEY_MEMBER_SINCE = "card_editor_member_since"

/**
 * Strictly structured editor for Loyalty & Rewards, Gift Cards, and Memberships & Clubs.
 * Uses Material 3 `DatePickerDialog` for all date fields, ISO-4217 currency selector +
 * validated numeric balance, masked PIN entry, and live 10-format barcode preview.
 */
@Composable
fun LoyaltyCardEditorScreen(
    existingPass: Pass?,
    initialBarcode: String,
    initialFormat: String,
    onNavigateBack: () -> Unit,
    onSave: (LoyaltyCardDraft) -> Unit,
    initialCategory: String = "",
    onScanBarcode: (() -> Unit)? = null,
    onPickDate: ((resultKey: String, initialIso: String) -> Unit)? = null,
) {
    val startKey = existingPass?.id ?: "$initialBarcode:$initialFormat:$initialCategory"
    var categoryName by rememberSaveable(startKey) {
        val raw = existingPass?.cardCategory?.ifBlank { initialCategory } ?: initialCategory
        mutableStateOf(CardCategory.fromStorage(raw).name)
    }
    var storeName by rememberSaveable(startKey) { mutableStateOf(existingPass?.organizationName.orEmpty()) }
    var cardNumber by rememberSaveable(startKey) {
        mutableStateOf(existingPass?.barcodeMessage?.ifBlank { initialBarcode } ?: initialBarcode)
    }
    var formatName by rememberSaveable(startKey) {
        mutableStateOf(WalletBarcodeFormat.fromStorageCode(existingPass?.barcodeFormat ?: initialFormat).name)
    }
    var accentRgb by rememberSaveable(startKey) {
        mutableStateOf(
            existingPass?.backgroundColor?.ifBlank { CardColors.DEFAULT_LOYALTY_RGB } ?: CardColors.DEFAULT_LOYALTY_RGB,
        )
    }
    var currencyCode by rememberSaveable(startKey) {
        mutableStateOf(
            existingPass?.balanceCurrency?.ifBlank { IsoCurrencies.defaultCurrencyCode() }
                ?: IsoCurrencies.defaultCurrencyCode(),
        )
    }
    var balanceAmount by rememberSaveable(startKey) {
        mutableStateOf(extractNumericBalance(existingPass?.balance.orEmpty(), existingPass?.balanceCurrency.orEmpty()))
    }
    var cardPin by rememberSaveable(startKey) { mutableStateOf(existingPass?.cardPin.orEmpty()) }
    var tierPresetName by rememberSaveable(startKey) {
        mutableStateOf(MembershipTierPreset.fromValue(existingPass?.membershipTier.orEmpty()).name)
    }
    var customTierText by rememberSaveable(startKey) {
        val existingTier = existingPass?.membershipTier.orEmpty()
        val preset = MembershipTierPreset.fromValue(existingTier)
        mutableStateOf(if (preset == MembershipTierPreset.CUSTOM) existingTier else "")
    }
    var memberSinceIso by rememberSaveable(startKey) { mutableStateOf(existingPass?.memberSinceDate.orEmpty()) }
    var expiryIso by rememberSaveable(startKey) {
        mutableStateOf(existingPass?.expirationDate?.let(::isoToDateInput).orEmpty())
    }
    var notes by rememberSaveable(startKey) { mutableStateOf(existingPass?.notes.orEmpty()) }

    if (onPickDate != null) {
        ResultEffect<String>(RESULT_KEY_CARD_EXPIRY) { selected -> expiryIso = selected }
        ResultEffect<String>(RESULT_KEY_MEMBER_SINCE) { selected -> memberSinceIso = selected }
    }

    val selectedCategory = remember(categoryName) { CardCategory.fromStorage(categoryName) }
    val selectedFormat = remember(formatName) { WalletBarcodeFormat.valueOf(formatName) }
    val selectedTierPreset = remember(tierPresetName) { MembershipTierPreset.valueOf(tierPresetName) }
    val barcodeError =
        remember(selectedFormat, cardNumber) {
            if (cardNumber.isBlank()) null else selectedFormat.validate(cardNumber)
        }
    val balanceValid = remember(balanceAmount) { IsoCurrencies.isValidNumericAmount(balanceAmount) }
    val canSave = storeName.isNotBlank() && cardNumber.isNotBlank() && barcodeError == null && balanceValid

    val title =
        if (existingPass == null) {
            stringResource(R.string.loyalty_editor_new_title)
        } else {
            stringResource(R.string.loyalty_editor_edit_title)
        }
    val storeLabel =
        if (selectedCategory == CardCategory.MEMBERSHIP) {
            stringResource(R.string.card_field_organization)
        } else {
            stringResource(R.string.loyalty_field_store)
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
        DetailSection(title = stringResource(R.string.loyalty_field_category)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = cat == selectedCategory,
                        onClick = { categoryName = cat.name },
                        label = { Text(stringResource(IdentityTypeLabels.cardCategoryRes(cat))) },
                    )
                }
            }
        }
        OutlinedTextField(
            value = storeName,
            onValueChange = { storeName = it },
            label = { Text(storeLabel) },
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
        CardEditorCategoryFields(
            state =
                CardCategoryFieldsState(
                    category = selectedCategory,
                    currencyCode = currencyCode,
                    balanceAmount = balanceAmount,
                    balanceValid = balanceValid,
                    cardPin = cardPin,
                    tierPreset = selectedTierPreset,
                    customTierText = customTierText,
                    memberSinceIso = memberSinceIso,
                    expiryIso = expiryIso,
                ),
            actions =
                CardCategoryFieldsActions(
                    onCurrencyChange = { currencyCode = it },
                    onBalanceChange = { balanceAmount = it },
                    onPinChange = { cardPin = it },
                    onTierPresetChange = { tierPresetName = it.name },
                    onCustomTierChange = { customTierText = it },
                    onPickMemberSince = { onPickDate?.invoke(RESULT_KEY_MEMBER_SINCE, memberSinceIso) },
                    onPickExpiry = { onPickDate?.invoke(RESULT_KEY_CARD_EXPIRY, expiryIso) },
                ),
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
                Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    PassBarcode(format = selectedFormat.storageCode, message = cardNumber.trim())
                }
            }
        }
        DetailSection(title = stringResource(R.string.loyalty_field_color)) {
            AccentColorRow(selectedRgb = accentRgb, onSelect = { accentRgb = it })
        }
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text(stringResource(R.string.loyalty_field_notes)) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        val tierValue = resolveTierValue(selectedCategory, selectedTierPreset, customTierText)
        Button(
            onClick = {
                onSave(
                    LoyaltyCardDraft(
                        existingPassId = existingPass?.id,
                        storeName = storeName,
                        cardNumber = cardNumber,
                        format = selectedFormat,
                        accentRgb = accentRgb,
                        kind = PassKind.STORE_CARD,
                        balance = if (selectedCategory == CardCategory.MEMBERSHIP) "" else balanceAmount.trim(),
                        expiryDateInput = expiryIso,
                        notes = notes,
                        cardCategory = selectedCategory,
                        balanceCurrency = if (selectedCategory == CardCategory.MEMBERSHIP) "" else currencyCode,
                        cardPin = if (selectedCategory == CardCategory.GIFT_CARD) cardPin.trim() else "",
                        membershipTier = tierValue,
                        memberSinceDate = if (selectedCategory == CardCategory.MEMBERSHIP) memberSinceIso else "",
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

private fun extractNumericBalance(
    balance: String,
    currency: String,
): String {
    val stripped =
        if (currency.isNotBlank() && balance.startsWith(currency, ignoreCase = true)) {
            balance.removePrefix(currency).trim()
        } else {
            balance.trim().trimStart('$', '€', '£', '¥', '₹')
        }
    return if (IsoCurrencies.isValidNumericAmount(stripped)) stripped else ""
}

@Composable
private fun resolveTierValue(
    category: CardCategory,
    preset: MembershipTierPreset,
    customText: String,
): String {
    if (category != CardCategory.MEMBERSHIP) return ""
    return if (preset == MembershipTierPreset.CUSTOM) {
        customText.trim()
    } else {
        stringResource(IdentityTypeLabels.membershipTierRes(preset))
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
private fun barcodeErrorMessage(error: BarcodeValidationError): String =
    when (error) {
        BarcodeValidationError.EMPTY -> ""
        BarcodeValidationError.DIGITS_ONLY -> stringResource(R.string.loyalty_error_barcode_digits)
        BarcodeValidationError.WRONG_LENGTH -> stringResource(R.string.loyalty_error_barcode_length)
        BarcodeValidationError.BAD_CHECK_DIGIT -> stringResource(R.string.loyalty_error_barcode_checksum)
        BarcodeValidationError.EVEN_DIGITS_REQUIRED -> stringResource(R.string.loyalty_error_barcode_even)
        BarcodeValidationError.UNSUPPORTED_CHARACTERS -> stringResource(R.string.loyalty_error_barcode_chars)
    }
