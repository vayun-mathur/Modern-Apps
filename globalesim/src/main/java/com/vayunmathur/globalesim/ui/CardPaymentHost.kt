package com.vayunmathur.globalesim.ui

import android.content.ActivityNotFoundException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.stripe.android.PaymentConfiguration
import com.stripe.android.model.CardParams
import com.stripe.android.model.ConfirmPaymentIntentParams
import com.stripe.android.model.PaymentMethodCreateParams
import com.stripe.android.payments.paymentlauncher.PaymentLauncher
import com.vayunmathur.globalesim.data.GlobalEsimPrefs
import com.vayunmathur.globalesim.domain.CardValidation.ValidCard
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.log.Log
import java.security.MessageDigest

private const val TAG = "CardPaymentHost"

/**
 * Stripe launcher for card payment, created once in [com.vayunmathur.globalesim.MainActivity]
 * (inside onCreate, before STARTED — ActivityResult registration is illegal
 * after that point, so it must never be created in tab composition, which
 * the pager can run after RESUMED). Null in previews.
 */
data class CardPaymentLaunchers(
    val paymentLauncher: PaymentLauncher,
)

/**
 * Card-payment orchestration for the Purchase tab: our own form
 * ([CardPaymentSheet]) confirmed via the activity-created [PaymentLauncher].
 * The ViewModel still owns secret fetch + credit watch and receives launcher
 * results directly — this host only presents, confirms, and closes the sheet
 * when the flow ends.
 *
 * Extracted from HomeScreen to keep ui files under the 350-line limit.
 * Previews pass null [launchers] (plus [onPresentPaymentSheet]) and render
 * launcher-free.
 */
@Composable
fun CardPaymentHost(
    state: EsimUiState,
    launchers: CardPaymentLaunchers?,
    sheetAmountCents: Long?,
    onDismissSheet: () -> Unit,
    onSheetAmountConsumed: () -> Unit,
    onStartCardPurchase: (amountCents: Long, publishableKey: String?, onKey: (String) -> Unit) -> Unit,
    onPresentPaymentSheet: ((secret: String) -> Unit)? = null,
    /**
     * A pending secret arrived with no card (and no launcher) left to
     * confirm it — e.g. the sheet was dismissed or recreated while the
     * secret was being fetched. The secret is abandoned through here so
     * the ViewModel can clear it; leaving it pending would keep every
     * top-up rail disabled (`busy` includes a pending secret) with no
     * reachable action that clears it.
     */
    onAbandonCardPurchase: () -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = remember(context) { GlobalEsimPrefs(context) }
    var publishableKey by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    // The validated card waits only for the secret; cleared on confirm.
    // Never logged or persisted — consumed into Stripe params immediately.
    var pendingCard by remember { mutableStateOf<ValidCard?>(null) }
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
                val card = pendingCard
                pendingCard = null
                val paymentLauncher = launchers?.paymentLauncher
                if (card != null && paymentLauncher != null) {
                    val cardParams =
                        CardParams(
                            number = card.number,
                            expMonth = card.expMonth,
                            expYear = card.expYear,
                            cvc = card.cvc,
                        )
                    val methodParams = PaymentMethodCreateParams.createCard(cardParams)
                    val confirmParams =
                        ConfirmPaymentIntentParams.createWithPaymentMethodCreateParams(
                            paymentMethodCreateParams = methodParams,
                            clientSecret = pendingSecret,
                        )
                    try {
                        confirming = true
                        paymentLauncher.confirm(confirmParams)
                    } catch (expected: IllegalStateException) {
                        Log.error(TAG, "Stripe confirmation failed to launch", expected)
                        confirming = false
                        onAbandonCardPurchase()
                    } catch (expected: ActivityNotFoundException) {
                        Log.error(TAG, "Stripe confirmation activity unavailable", expected)
                        confirming = false
                        onAbandonCardPurchase()
                    }
                } else {
                    // No card/launcher can ever confirm this secret now.
                    // Abandon it instead of consuming it as "presented":
                    // an orphaned pending secret disables both top-up
                    // rails in TopUpCard with nothing left to clear it.
                    onAbandonCardPurchase()
                }
            }
        }
    }
    // The launcher callback clears the secret via finishCardPurchase; that is
    // the flow-done signal: close the sheet and drop the confirming state.
    LaunchedEffect(pendingSecret, confirming, sheetAmountCents) {
        if (sheetAmountCents != null && confirming && pendingSecret == null && !state.loading) {
            confirming = false
            onSheetAmountConsumed()
        }
    }
    if (sheetAmountCents != null) {
        CardPaymentSheet(
            amountCents = sheetAmountCents,
            busy = state.loading,
            confirming = confirming,
            onPayWithCard = { card ->
                pendingCard = card
                onStartCardPurchase(sheetAmountCents, publishableKey) { key ->
                    publishableKey = key
                    prefs.saveStripeKey(key)
                    PaymentConfiguration.init(context, key)
                }
            },
            onDismiss = {
                // Never dismiss while a secret fetch is in flight: the
                // guard below would pass (secret still null, not yet
                // confirming) but the arriving secret would have no card
                // left to confirm it. Busy already disables the fields.
                if (!confirming && !state.loading && state.pendingClientSecret == null) {
                    pendingCard = null
                    onDismissSheet()
                }
            },
        )
    }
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
