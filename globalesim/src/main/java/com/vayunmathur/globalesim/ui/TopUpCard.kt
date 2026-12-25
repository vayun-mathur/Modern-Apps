package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.domain.QuoteMath.FIRST_PAYMENT_MIN_CENTS
import com.vayunmathur.globalesim.domain.QuoteMath.PAYMENT_MAX_CENTS
import com.vayunmathur.globalesim.platform.openCryptoCheckout
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger

private val MIN_TOUCH_TARGET = 48.dp

/**
 * Custom-amount top-up: $10–$20 on the first purchase (before an eSIM exists)
 * or $5–$20 on repeat top-ups, paid by card or crypto (+5% bonus). Payment
 * funds the eSIM wallet directly; the ViewModel watches the balance, so there
 * is no manual "I've paid" step.
 */
@Composable
fun TopUpCard(
    busy: Boolean,
    onBuyWithCard: (Long) -> Unit,
    onBuyWithCrypto: (Long) -> Unit,
    pendingInvoiceUrl: String?,
    onClearCryptoInvoice: () -> Unit,
    modifier: Modifier = Modifier,
    minPaymentCents: Long = FIRST_PAYMENT_MIN_CENTS,
    initialAmountText: String = "",
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val messenger = rememberMessenger()
    val noAppFound = stringResource(R.string.no_app_found)
    val cryptoBonusDesc = stringResource(R.string.crypto_bonus_description)
    val pendingCheckoutDesc = stringResource(R.string.pending_crypto_checkout)
    var amountText by rememberSaveable { mutableStateOf(initialAmountText) }
    val amountCents = remember(amountText) { QuoteMath.parseAmountCents(amountText) }
    val amountOk = amountCents != null && amountCents in minPaymentCents..PAYMENT_MAX_CENTS
    val inputError: String? =
        when {
            amountText.isBlank() -> null
            amountCents == null -> stringResource(R.string.topup_invalid_amount)
            amountCents < minPaymentCents ->
                stringResource(R.string.topup_minimum_payment, QuoteMath.formatCents(minPaymentCents))
            amountCents > PAYMENT_MAX_CENTS ->
                stringResource(R.string.topup_max_payment, QuoteMath.formatCents(PAYMENT_MAX_CENTS))
            else -> null
        }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text(stringResource(R.string.topup_amount_label)) },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                singleLine = true,
                isError = inputError != null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (inputError != null) {
                Text(
                    inputError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .padding(top = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { amountCents?.let(onBuyWithCard) },
                    enabled = !busy && amountOk,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = MIN_TOUCH_TARGET),
                ) {
                    Text(
                        stringResource(R.string.card_topup),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BadgedBox(badge = "+5%", modifier = Modifier.weight(1f)) {
                    Button(
                        onClick = { amountCents?.let(onBuyWithCrypto) },
                        enabled = !busy && amountOk && pendingInvoiceUrl == null,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                                .semantics { stateDescription = cryptoBonusDesc },
                    ) {
                        Text(
                            stringResource(R.string.crypto_topup),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (pendingInvoiceUrl != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (!openCryptoCheckout(context, pendingInvoiceUrl)) {
                                messenger.show(noAppFound)
                            }
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = MIN_TOUCH_TARGET),
                    ) {
                        Text(
                            stringResource(R.string.reopen_checkout),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = onClearCryptoInvoice,
                        modifier =
                            Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                                .semantics { stateDescription = pendingCheckoutDesc },
                    ) {
                        Text(
                            stringResource(R.string.cancel),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.topup_network_balance_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Small visual pill badge overlapped on the top-end corner of [content]. */
@Composable
private fun BadgedBox(
    badge: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier) {
        content()
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-8).dp)
                    .clearAndSetSemantics {},
        ) {
            Text(
                badge,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
