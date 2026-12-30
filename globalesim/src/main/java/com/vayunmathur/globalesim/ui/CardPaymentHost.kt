package com.vayunmathur.globalesim.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.data.GlobalEsimPrefs
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.StripeCardInput
import com.vayunmathur.library.network.StripeClient
import com.vayunmathur.library.network.StripeConfirmResult
import com.vayunmathur.library.ui.StripeCheckoutConfirmOutcome
import com.vayunmathur.library.ui.StripeCheckoutResult
import com.vayunmathur.library.ui.rememberStripeCheckout
import java.security.MessageDigest

private const val TAG = "CardPaymentHost"

/**
 * Card-payment orchestration for the Purchase tab: fetches a PaymentIntent via
 * [onStartCardPurchase] and presents the native Compose card checkout sheet
 * ([rememberStripeCheckout]) bridged to [StripeClient] over `NetworkClient`.
 *
 * Previews and tests may pass [onPresentPaymentSheet] to observe secret
 * presentation without opening the sheet.
 */
@Composable
fun CardPaymentHost(
    state: EsimUiState,
    pendingAmountCents: Long?,
    onAmountConsumed: () -> Unit,
    onStartCardPurchase: (amountCents: Long, publishableKey: String?, onKey: (String) -> Unit) -> Unit,
    onCardPaymentCompleted: () -> Unit = {},
    onCardPaymentCanceled: () -> Unit = {},
    onCardPaymentFailed: (String) -> Unit = {},
    onPresentPaymentSheet: ((secret: String) -> Unit)? = null,
    /**
     * A pending secret arrived with no usable publishable key (or malformed
     * credentials) left to confirm it — e.g. after recreation when the key
     * cache was cleared. Abandoning clears `pendingClientSecret` in the
     * ViewModel so TopUpCard's rails do not stay disabled forever.
     */
    onAbandonCardPurchase: () -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = remember(context) { GlobalEsimPrefs(context) }
    var publishableKey by remember { mutableStateOf<String?>(null) }
    val appName = stringResource(R.string.app_name)
    val payButtonLabel =
        pendingAmountCents
            ?.let { cents -> stringResource(R.string.pay_amount, QuoteMath.formatCents(cents)) }
            .orEmpty()

    val stripeCheckout =
        rememberStripeCheckout(
            onConfirm = { request, card ->
                StripeClient
                    .confirmCardPayment(
                        publishableKey = request.publishableKey,
                        clientSecret = request.clientSecret,
                        card =
                            StripeCardInput(
                                number = card.number,
                                expMonth = card.expMonth,
                                expYear = card.expYear,
                                cvc = card.cvc,
                                postalCode = card.postalCode,
                            ),
                    ).toCheckoutOutcome()
            },
            onCheckStatus = { request ->
                StripeClient
                    .checkPaymentIntentAfterRedirect(
                        publishableKey = request.publishableKey,
                        clientSecret = request.clientSecret,
                    ).toCheckoutOutcome()
            },
        ) { result ->
            onAmountConsumed()
            when (result) {
                is StripeCheckoutResult.Completed -> onCardPaymentCompleted()
                is StripeCheckoutResult.Canceled -> onCardPaymentCanceled()
                is StripeCheckoutResult.Failed -> {
                    Log.error(TAG, "Stripe checkout failed")
                    onCardPaymentFailed(result.message)
                }
            }
        }

    // Start the intent fetch as soon as the user picks a card top-up amount.
    LaunchedEffect(pendingAmountCents) {
        val cents = pendingAmountCents ?: return@LaunchedEffect
        val keyHint = publishableKey?.takeIf { it.isNotBlank() } ?: prefs.getCachedStripeKey()
        onStartCardPurchase(cents, keyHint) { key ->
            publishableKey = key
            prefs.saveStripeKey(key)
        }
    }

    // Confirm each client secret once. Save only a one-way SHA-256 fingerprint
    // across recreation so the raw Stripe client_secret never enters SavedState.
    val pendingSecret = state.pendingClientSecret
    var presentedSecretHash by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingSecret) {
        val secretHash = pendingSecret?.let(::secretFingerprint)
        if (pendingSecret != null && secretHash != presentedSecretHash) {
            presentedSecretHash = secretHash
            if (onPresentPaymentSheet != null) {
                onPresentPaymentSheet.invoke(pendingSecret)
            } else {
                val key = publishableKey?.takeIf { it.isNotBlank() } ?: prefs.getCachedStripeKey()
                val presented =
                    if (key != null) {
                        stripeCheckout.present(
                            clientSecret = pendingSecret,
                            publishableKey = key,
                            merchantDisplayName = appName,
                            payButtonLabel = payButtonLabel,
                        )
                    } else {
                        false
                    }
                if (!presented) {
                    onAmountConsumed()
                    onAbandonCardPurchase()
                }
            }
        }
    }

    // Reset pendingAmountCents if the intent fetch failed before producing a secret.
    LaunchedEffect(state.loading, pendingSecret, pendingAmountCents) {
        if (pendingAmountCents != null && !state.loading && pendingSecret == null && state.message != null) {
            onAmountConsumed()
        }
    }
}

private fun StripeConfirmResult.toCheckoutOutcome(): StripeCheckoutConfirmOutcome =
    when (this) {
        StripeConfirmResult.Succeeded,
        StripeConfirmResult.Processing,
        -> StripeCheckoutConfirmOutcome.Succeeded

        is StripeConfirmResult.RequiresRedirect ->
            StripeCheckoutConfirmOutcome.RequiresRedirect(
                redirectUrl = redirectUrl,
                returnUrl = returnUrl,
            )

        is StripeConfirmResult.Failed -> StripeCheckoutConfirmOutcome.Failed(message)
    }

private const val HEX_CHARS = "0123456789abcdef"

private fun secretFingerprint(secret: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (byte in digest) {
        val v = byte.toInt() and 0xFF
        sb.append(HEX_CHARS[v ushr 4]).append(HEX_CHARS[v and 0x0F])
    }
    return sb.toString()
}
