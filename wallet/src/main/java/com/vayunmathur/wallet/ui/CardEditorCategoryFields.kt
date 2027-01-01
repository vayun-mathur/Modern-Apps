package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.CardCategory
import com.vayunmathur.wallet.domain.IsoCurrencies
import com.vayunmathur.wallet.domain.MembershipTierPreset

/** Structured category-specific state for [CardEditorCategoryFields]. */
data class CardCategoryFieldsState(
    val category: CardCategory,
    val currencyCode: String,
    val balanceAmount: String,
    val balanceValid: Boolean,
    val cardPin: String,
    val tierPreset: MembershipTierPreset,
    val customTierText: String,
    val memberSinceIso: String,
    val expiryIso: String,
)

/** Callbacks for [CardEditorCategoryFields]. */
data class CardCategoryFieldsActions(
    val onCurrencyChange: (String) -> Unit,
    val onBalanceChange: (String) -> Unit,
    val onPinChange: (String) -> Unit,
    val onTierPresetChange: (MembershipTierPreset) -> Unit,
    val onCustomTierChange: (String) -> Unit,
    val onPickMemberSince: () -> Unit,
    val onPickExpiry: () -> Unit,
)

/** Strictly structured category-specific inputs for Loyalty, Gift Card, and Membership editors. */
@Composable
fun CardEditorCategoryFields(
    state: CardCategoryFieldsState,
    actions: CardCategoryFieldsActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.category == CardCategory.GIFT_CARD) {
            GiftCardPinField(pin = state.cardPin, onPinChange = actions.onPinChange)
        }
        if (state.category == CardCategory.GIFT_CARD || state.category == CardCategory.LOYALTY) {
            CurrencyBalanceRow(
                currencyCode = state.currencyCode,
                balanceAmount = state.balanceAmount,
                balanceValid = state.balanceValid,
                onCurrencyChange = actions.onCurrencyChange,
                onBalanceChange = actions.onBalanceChange,
            )
        }
        if (state.category == CardCategory.MEMBERSHIP) {
            StructuredDropdownField(
                label = stringResource(R.string.card_field_tier),
                selected = state.tierPreset,
                options = MembershipTierPreset.entries,
                optionLabel = { preset -> stringResource(IdentityTypeLabels.membershipTierRes(preset)) },
                onSelect = actions.onTierPresetChange,
            )
            if (state.tierPreset == MembershipTierPreset.CUSTOM) {
                OutlinedTextField(
                    value = state.customTierText,
                    onValueChange = actions.onCustomTierChange,
                    label = { Text(stringResource(R.string.card_field_tier_custom)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            StructuredDateField(
                label = stringResource(R.string.card_field_member_since),
                isoDate = state.memberSinceIso,
                onPickDate = actions.onPickMemberSince,
            )
        }
        StructuredDateField(
            label = stringResource(R.string.card_field_expiry_date),
            isoDate = state.expiryIso,
            onPickDate = actions.onPickExpiry,
        )
    }
}

@Composable
private fun GiftCardPinField(
    pin: String,
    onPinChange: (String) -> Unit,
) {
    var revealPin by rememberSaveable { mutableStateOf(false) }
    val desc = if (revealPin) stringResource(R.string.sensitive_hide) else stringResource(R.string.sensitive_reveal)
    OutlinedTextField(
        value = pin,
        onValueChange = onPinChange,
        label = { Text(stringResource(R.string.card_field_pin)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        visualTransformation = if (revealPin) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(
                onClick = { revealPin = !revealPin },
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = desc },
            ) {
                if (revealPin) IconVisibilityOff() else IconVisible()
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CurrencyBalanceRow(
    currencyCode: String,
    balanceAmount: String,
    balanceValid: Boolean,
    onCurrencyChange: (String) -> Unit,
    onBalanceChange: (String) -> Unit,
) {
    val selectedCurrency = IsoCurrencies.byCode(currencyCode) ?: IsoCurrencies.all.first()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StructuredDropdownField(
            label = stringResource(R.string.card_field_currency),
            selected = selectedCurrency,
            options = IsoCurrencies.all,
            optionLabel = { "${it.code} (${it.symbol})" },
            onSelect = { onCurrencyChange(it.code) },
            modifier = Modifier.weight(0.45f),
        )
        OutlinedTextField(
            value = balanceAmount,
            onValueChange = onBalanceChange,
            label = { Text(stringResource(R.string.card_field_balance_amount)) },
            singleLine = true,
            isError = !balanceValid,
            supportingText =
                if (!balanceValid) ({ Text(stringResource(R.string.card_error_balance_amount)) }) else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(0.55f),
        )
    }
}
