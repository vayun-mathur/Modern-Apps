package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.CardValidation
import com.vayunmathur.globalesim.domain.CardValidation.CardFieldError
import com.vayunmathur.globalesim.domain.CardValidation.ValidCard
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SheetValue
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberBottomSheetState

private val SHEET_CONTENT_MAX_WIDTH = 560.dp
private val MIN_TOUCH_TARGET = 48.dp

internal data class CardPaymentInitialFields(
    val number: String = "",
    val expiry: String = "",
    val cvc: String = "",
    val touched: Boolean = false,
)

/**
 * App-themed card payment sheet: own number/expiry/CVC fields. Emits
 * validated [ValidCard] params only — no Stripe imports here, so previews
 * render launcher-free and no PAN/expiry/CVC ever touches logging, disk,
 * or Android SavedState. Callers build `PaymentMethodCreateParams` from the
 * result and must drop field references after confirm.
 */
@Composable
fun CardPaymentSheet(
    amountCents: Long,
    busy: Boolean,
    confirming: Boolean,
    onPayWithCard: (ValidCard) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier, sheetState = sheetState) {
        CardPaymentForm(
            amountCents = amountCents,
            busy = busy,
            confirming = confirming,
            onPayWithCard = onPayWithCard,
        )
    }
}

@Composable
internal fun CardPaymentForm(
    amountCents: Long,
    busy: Boolean,
    confirming: Boolean,
    onPayWithCard: (ValidCard) -> Unit,
    modifier: Modifier = Modifier,
    initialFields: CardPaymentInitialFields = CardPaymentInitialFields(),
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = SHEET_CONTENT_MAX_WIDTH)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                stringResource(R.string.pay_amount, QuoteMath.formatCents(amountCents)),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            // Payment card fields stay strictly in memory (never rememberSaveable)
            // so raw PAN, expiry, and CVC are never serialized into SavedState.
            var number by remember { mutableStateOf(initialFields.number) }
            var expiry by remember { mutableStateOf(TextFieldValue(initialFields.expiry)) }
            var cvc by remember { mutableStateOf(initialFields.cvc) }
            // Validate only after interaction, like TopUpCard's amount field.
            var touched by remember { mutableStateOf(initialFields.touched) }
            val numberErrorCode =
                remember(number, touched) {
                    if (touched) CardValidation.numberErrorCode(number) else null
                }
            val expiryErrorCode =
                remember(expiry.text, touched) {
                    if (touched) CardValidation.expiryErrorCode(expiry.text) else null
                }
            val cvcErrorCode =
                remember(cvc, touched) {
                    if (touched) CardValidation.cvcErrorCode(cvc) else null
                }
            val numberError = numberErrorCode?.let { cardErrorText(it) }
            val expiryError = expiryErrorCode?.let { cardErrorText(it) }
            val cvcError = cvcErrorCode?.let { cardErrorText(it) }
            val validCard =
                remember(number, expiry.text, cvc) {
                    CardValidation.validCard(number, expiry.text, cvc)
                }
            val focus = LocalFocusManager.current
            val fieldsEnabled = !busy && !confirming
            OutlinedTextField(
                value = number,
                onValueChange = {
                    number = it.filter { c -> c.isDigit() || c == ' ' }.take(23)
                    touched = true
                },
                label = { Text(stringResource(R.string.card_number_label)) },
                placeholder = { Text("0000 0000 0000 0000") },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) }),
                singleLine = true,
                enabled = fieldsEnabled,
                isError = numberError != null,
                supportingText =
                    numberError?.let { errorText ->
                        {
                            Text(
                                errorText,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = expiry,
                    onValueChange = { incoming ->
                        expiry = formatExpiryField(expiry.text, incoming)
                        touched = true
                    },
                    label = { Text(stringResource(R.string.expiry_label)) },
                    placeholder = { Text(stringResource(R.string.expiry_placeholder)) },
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                        ),
                    keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) }),
                    singleLine = true,
                    enabled = fieldsEnabled,
                    isError = expiryError != null,
                    supportingText =
                        expiryError?.let { errorText ->
                            {
                                Text(
                                    errorText,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        },
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = cvc,
                    onValueChange = {
                        cvc = it.filter { c -> c.isDigit() }.take(4)
                        touched = true
                    },
                    label = { Text(stringResource(R.string.cvc_label)) },
                    placeholder = { Text("123") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    singleLine = true,
                    enabled = fieldsEnabled,
                    isError = cvcError != null,
                    supportingText =
                        cvcError?.let { errorText ->
                            {
                                Text(
                                    errorText,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        },
                    modifier = Modifier.weight(1f),
                )
            }
            val paying = busy || confirming
            Button(
                onClick = {
                    touched = true
                    validCard?.let(onPayWithCard)
                },
                enabled = !paying && validCard != null,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .defaultMinSize(minHeight = MIN_TOUCH_TARGET),
            ) {
                Text(
                    if (paying) {
                        stringResource(R.string.confirming)
                    } else {
                        stringResource(R.string.pay_amount, QuoteMath.formatCents(amountCents))
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier.semantics {
                            if (paying) liveRegion = LiveRegionMode.Polite
                        },
                )
            }
        }
    }
}

@Composable
private fun cardErrorText(error: CardFieldError): String =
    when (error) {
        CardFieldError.NON_DIGITS -> stringResource(R.string.card_number_digits_only)
        CardFieldError.INVALID_NUMBER -> stringResource(R.string.card_number_invalid)
        CardFieldError.INVALID_EXPIRY -> stringResource(R.string.card_expiry_format)
        CardFieldError.EXPIRED -> stringResource(R.string.card_expiry_expired)
        CardFieldError.INVALID_CVC -> stringResource(R.string.card_cvc_invalid)
    }

/**
 * Filter expiry input to digits and at most one `/` (max 7 chars) and
 * auto-insert `/` after the two-digit month when entering digits on a
 * numeric keypad without a slash key.
 */
private fun formatExpiryField(
    previousText: String,
    incoming: TextFieldValue,
): TextFieldValue {
    val sb = StringBuilder(7)
    var seenSlash = false
    for (c in incoming.text) {
        if (sb.length >= 7) break
        if (c.isDigit()) {
            sb.append(c)
        } else if (c == '/' && !seenSlash) {
            seenSlash = true
            sb.append(c)
        }
    }
    val filtered = sb.toString()
    if (!seenSlash && filtered.length > previousText.length && filtered.length >= 3) {
        val formatted = filtered.take(2) + "/" + filtered.drop(2)
        return TextFieldValue(formatted, TextRange(formatted.length))
    }
    return if (filtered != incoming.text) {
        TextFieldValue(filtered, TextRange(incoming.selection.start.coerceAtMost(filtered.length)))
    } else {
        incoming
    }
}
